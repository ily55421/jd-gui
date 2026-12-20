/*
 * Copyright (c) 2008-2019 Emmanuel Dupuy.
 * This project is distributed under the GPLv3 license.
 * This is a Copyleft license that gives the user the right to use,
 * copy and modify the code freely for non-commercial purposes.
 */

package org.jd.gui.service.indexer;

import org.jd.gui.api.API;
import org.jd.gui.api.model.Container;
import org.jd.gui.api.model.Indexes;
import org.jd.gui.util.exception.ExceptionUtil;
import org.objectweb.asm.*;
import org.objectweb.asm.signature.SignatureReader;
import org.objectweb.asm.signature.SignatureVisitor;

import java.io.InputStream;
import java.util.Collection;
import java.util.HashSet;
import java.util.Map;
import java.util.regex.Pattern;

import static org.objectweb.asm.ClassReader.*;

/**
 * 线程安全的 class 文件索引器：所有中间状态都保存在单次 index() 调用的局部上下文中。
 */
public class ClassFileIndexerProvider extends AbstractIndexerProvider {

    @Override public String[] getSelectors() { return appendSelectors("*:file:*.class"); }

    @Override
    public Pattern getPathPattern() {
        if (externalPathPattern == null) {
            return Pattern.compile("^((?!module-info\\.class).)*$");
        } else {
            return externalPathPattern;
        }
    }

    @Override
    @SuppressWarnings("unchecked")
    public void index(API api, Container.Entry entry, Indexes indexes) {
        if (Thread.currentThread().isInterrupted()) {
            return;
        }
        IndexContext context = new IndexContext();
        try (InputStream inputStream = entry.getInputStream()) {
            // Index field, method, interfaces & super type
            ClassReader classReader = new ClassReader(inputStream);
            classReader.accept(context.classIndexer, SKIP_CODE|SKIP_DEBUG|SKIP_FRAMES);

            // Index descriptors
            for (String descriptor : context.descriptorSet) {
                new SignatureReader(descriptor).accept(context.signatureIndexer);
            }

            // Index references
            char[] buffer = new char[classReader.getMaxStringLength()];

            for (int i=classReader.getItemCount()-1; i>0; i--) {
                int startIndex = classReader.getItem(i);

                if (startIndex != 0) {
                    int tag = classReader.readByte(startIndex-1);

                    switch (tag) {
                        case 7: // CONSTANT_Class
                            String className = classReader.readUTF8(startIndex, buffer);
                            if (className.startsWith("[")) {
                                new SignatureReader(className).acceptType(context.signatureIndexer);
                            } else {
                                context.typeReferenceSet.add(className);
                            }
                            break;
                        case 8: // CONSTANT_String
                            String str = classReader.readUTF8(startIndex, buffer);
                            context.stringSet.add(str);
                            break;
                        case 9: // CONSTANT_Fieldref
                            int nameAndTypeItem = classReader.readUnsignedShort(startIndex+2);
                            int nameAndTypeIndex = classReader.getItem(nameAndTypeItem);
                            tag = classReader.readByte(nameAndTypeIndex-1);
                            if (tag == 12) { // CONSTANT_NameAndType
                                String fieldName = classReader.readUTF8(nameAndTypeIndex, buffer);
                                context.fieldReferenceSet.add(fieldName);
                            }
                            break;
                        case 10: // CONSTANT_Methodref:
                        case 11: // CONSTANT_InterfaceMethodref:
                            nameAndTypeItem = classReader.readUnsignedShort(startIndex+2);
                            nameAndTypeIndex = classReader.getItem(nameAndTypeItem);
                            tag = classReader.readByte(nameAndTypeIndex-1);
                            if (tag == 12) { // CONSTANT_NameAndType
                                String methodName = classReader.readUTF8(nameAndTypeIndex, buffer);
                                if ("<init>".equals(methodName)) {
                                    int classItem = classReader.readUnsignedShort(startIndex);
                                    int classIndex = classReader.getItem(classItem);
                                    className = classReader.readUTF8(classIndex, buffer);
                                    context.constructorReferenceSet.add(className);
                                } else {
                                    context.methodReferenceSet.add(methodName);
                                }
                            }
                            break;
                    }
                }
            }

            String typeName = context.classIndexer.name;

            // Append sets to indexes
            addToIndexes(indexes, "typeDeclarations", context.typeDeclarationSet, entry);
            addToIndexes(indexes, "constructorDeclarations", context.constructorDeclarationSet, entry);
            addToIndexes(indexes, "methodDeclarations", context.methodDeclarationSet, entry);
            addToIndexes(indexes, "fieldDeclarations", context.fieldDeclarationSet, entry);
            addToIndexes(indexes, "typeReferences", context.typeReferenceSet, entry);
            addToIndexes(indexes, "constructorReferences", context.constructorReferenceSet, entry);
            addToIndexes(indexes, "methodReferences", context.methodReferenceSet, entry);
            addToIndexes(indexes, "fieldReferences", context.fieldReferenceSet, entry);
            addToIndexes(indexes, "strings", context.stringSet, entry);

            // Populate map [super type name : [sub type name]]
            if (context.superTypeNameSet.size() > 0) {
                Map<String, Collection> index = indexes.getIndex("subTypeNames");

                for (String superTypeName : context.superTypeNameSet) {
                    index.get(superTypeName).add(typeName);
                }
            }
        } catch (Exception e) {
            assert ExceptionUtil.printStackTrace(e);
        }
    }

    /**
     * 单次索引调用的局部上下文，避免并发索引互相污染。
     */
    protected static class IndexContext {
        protected HashSet<String> typeDeclarationSet = new HashSet<>();
        protected HashSet<String> constructorDeclarationSet = new HashSet<>();
        protected HashSet<String> methodDeclarationSet = new HashSet<>();
        protected HashSet<String> fieldDeclarationSet = new HashSet<>();
        protected HashSet<String> typeReferenceSet = new HashSet<>();
        protected HashSet<String> constructorReferenceSet = new HashSet<>();
        protected HashSet<String> methodReferenceSet = new HashSet<>();
        protected HashSet<String> fieldReferenceSet = new HashSet<>();
        protected HashSet<String> stringSet = new HashSet<>();
        protected HashSet<String> superTypeNameSet = new HashSet<>();
        protected HashSet<String> descriptorSet = new HashSet<>();

        protected AnnotationIndexer annotationIndexer = new AnnotationIndexer(this);
        protected ClassIndexer classIndexer = new ClassIndexer(this);
        protected SignatureIndexer signatureIndexer = new SignatureIndexer(this);
    }

    protected static class ClassIndexer extends ClassVisitor {
        protected IndexContext context;
        protected FieldIndexer fieldIndexer;
        protected MethodIndexer methodIndexer;

        protected String name;

        public ClassIndexer(IndexContext context) {
            super(Opcodes.ASM7);
            this.context = context;
            this.fieldIndexer = new FieldIndexer(context, context.annotationIndexer);
            this.methodIndexer = new MethodIndexer(context, context.annotationIndexer);
        }

        @Override
        public void visit(int version, int access, String name, String signature, String superName, String[] interfaces) {
            this.name = name;
            context.typeDeclarationSet.add(name);

            if (superName != null) {
                context.superTypeNameSet.add(superName);
            }

            if (interfaces != null) {
                for (int i=interfaces.length-1; i>=0; i--) {
                    context.superTypeNameSet.add(interfaces[i]);
                }
            }
        }

        @Override
        public AnnotationVisitor visitAnnotation(String desc, boolean visible) {
            context.descriptorSet.add(desc);
            return context.annotationIndexer;
        }

        @Override
        public AnnotationVisitor visitTypeAnnotation(int typeRef, TypePath typePath, String desc, boolean visible) {
            context.descriptorSet.add(desc);
            return context.annotationIndexer;
        }

        @Override
        public FieldVisitor visitField(int access, String name, String desc, String signature, Object value) {
            context.fieldDeclarationSet.add(name);
            context.descriptorSet.add(signature==null ? desc : signature);
            return fieldIndexer;
        }

        @Override
        public MethodVisitor visitMethod(int access, String name, String desc, String signature, String[] exceptions) {
            if ("<init>".equals(name)) {
                context.constructorDeclarationSet.add(this.name);
            } else if (! "<clinit>".equals(name)) {
                context.methodDeclarationSet.add(name);
            }

            context.descriptorSet.add(signature==null ? desc : signature);

            if (exceptions != null) {
                for (int i=exceptions.length-1; i>=0; i--) {
                    context.typeReferenceSet.add(exceptions[i]);
                }
            }
            return methodIndexer;
        }
    }

    protected static class SignatureIndexer extends SignatureVisitor {
        protected IndexContext context;

        SignatureIndexer(IndexContext context) {
            super(Opcodes.ASM7);
            this.context = context;
        }

        @Override public void visitClassType(String name) { context.typeReferenceSet.add(name); }
    }

    protected static class AnnotationIndexer extends AnnotationVisitor {
        protected IndexContext context;

        public AnnotationIndexer(IndexContext context) {
            super(Opcodes.ASM7);
            this.context = context;
        }

        @Override public void visitEnum(String name, String desc, String value) { context.descriptorSet.add(desc); }

        @Override
        public AnnotationVisitor visitAnnotation(String name, String desc) {
            context.descriptorSet.add(desc);
            return this;
        }
    }

    protected static class FieldIndexer extends FieldVisitor {
        protected IndexContext context;
        protected AnnotationIndexer annotationIndexer;

        public FieldIndexer(IndexContext context, AnnotationIndexer annotationIndexer) {
            super(Opcodes.ASM7);
            this.context = context;
            this.annotationIndexer = annotationIndexer;
        }

        @Override
        public AnnotationVisitor visitAnnotation(String desc, boolean visible) {
            context.descriptorSet.add(desc);
            return annotationIndexer;
        }

        @Override
        public AnnotationVisitor visitTypeAnnotation(int typeRef, TypePath typePath, String desc, boolean visible) {
            context.descriptorSet.add(desc);
            return annotationIndexer;
        }
    }

    protected static class MethodIndexer extends MethodVisitor {
        protected IndexContext context;
        protected AnnotationIndexer annotationIndexer;

        public MethodIndexer(IndexContext context, AnnotationIndexer annotationIndexer) {
            super(Opcodes.ASM7);
            this.context = context;
            this.annotationIndexer = annotationIndexer;
        }

        @Override
        public AnnotationVisitor visitAnnotation(String desc, boolean visible) {
            context.descriptorSet.add(desc);
            return annotationIndexer;
        }

        @Override
        public AnnotationVisitor visitTypeAnnotation(int typeRef, TypePath typePath, String desc, boolean visible) {
            context.descriptorSet.add(desc);
            return annotationIndexer;
        }

        @Override
        public AnnotationVisitor visitParameterAnnotation(int parameter, String desc, boolean visible) {
            context.descriptorSet.add(desc);
            return annotationIndexer;
        }
    }
}
