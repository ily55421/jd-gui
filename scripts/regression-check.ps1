<#
.SYNOPSIS
    JD-GUI 回归验证自动检查脚本（Windows / PowerShell 7）。

.DESCRIPTION
    默认执行：.\gradlew.bat test jar packageWindows，然后校验：
      1. 自动化测试 XML：总数、失败/跳过、43 项基线测试是否全部通过；
      2. dem.war 固定语料指纹与 [dem.war]/[repeat] 基准指标输出；
      3. fat JAR：Manifest、SPI、provider 类、module-info/签名排除；
      4. app-image：exe 版本、内置运行时 Java、内置 JAR 与 build/libs JAR 一致性；
      5. 静态扫描：jdeps 模块/内部 API、jdeprscan forRemoval 已知例外；
      6. 输出 Markdown 报告到 build/regression-report/regression-<时间>.md。

    脚本只负责硬性/一致性检查；手工条目 FR/CM 与性能波动评审请按
    JD-GUI回归验证基准与测试条目.md 执行，并将结果写入回归报告。

.PARAMETER SkipBuild
    跳过 Gradle 构建，复用现有测试结果与构建产物。

.PARAMETER SkipPackage
    跳过 packageWindows 与 app-image 校验（仅做快速自动化/产物检查）。

.PARAMETER SkipStaticScan
    跳过 jdeps / jdeprscan 静态扫描。

.PARAMETER Clean
    在 Gradle 任务前追加 clean（会删除 build/，需先关闭运行中的 JD-GUI.exe）。

.EXAMPLE
    pwsh -NoProfile -ExecutionPolicy Bypass -File .\scripts\regression-check.ps1
    pwsh -NoProfile -ExecutionPolicy Bypass -File .\scripts\regression-check.ps1 -SkipBuild -SkipPackage -SkipStaticScan
#>
[CmdletBinding()]
param(
    [switch]$SkipBuild,
    [switch]$SkipPackage,
    [switch]$SkipStaticScan,
    [switch]$Clean
)

$ErrorActionPreference = 'Stop'

$root = Split-Path -Parent $PSScriptRoot
$baselinePath = Join-Path $PSScriptRoot 'regression-baseline.json'
if (-not (Test-Path -Path $baselinePath -PathType Leaf)) {
    throw "未找到回归基准文件: $baselinePath"
}
$script:Baseline = Get-Content -Raw -Encoding UTF8 $baselinePath | ConvertFrom-Json

$reportDir = Join-Path $root 'build\regression-report'
New-Item -ItemType Directory -Path $reportDir -Force | Out-Null
$stamp = Get-Date -Format 'yyyyMMdd-HHmmss'
$summaryPath = Join-Path $reportDir "regression-$stamp.md"

$script:Lines = [System.Collections.Generic.List[string]]::new()
$script:Passes = [System.Collections.Generic.List[string]]::new()
$script:Warns = [System.Collections.Generic.List[string]]::new()
$script:Fails = [System.Collections.Generic.List[string]]::new()

function Add-Line {
    param([string]$Text = '')
    $script:Lines.Add($Text)
    Write-Host $Text
}

function Add-Pass {
    param([string]$Message)
    $script:Passes.Add($Message)
    Add-Line "[PASS] $Message"
}

function Add-Warn {
    param([string]$Message)
    $script:Warns.Add($Message)
    Add-Line "[WARN] $Message"
}

function Add-Fail {
    param([string]$Message)
    $script:Fails.Add($Message)
    Add-Line "[FAIL] $Message"
}

function Write-Summary {
    Add-Line ''
    Add-Line '## 判定'
    Add-Line ''
    Add-Line "- 硬性检查汇总: PASS=$($script:Passes.Count) WARN=$($script:Warns.Count) FAIL=$($script:Fails.Count)"
    if ($script:Fails.Count -gt 0) {
        Add-Line '- 阻断项:'
        foreach ($item in $script:Fails) {
            Add-Line "  - $item"
        }
    }
    if ($script:Warns.Count -gt 0) {
        Add-Line '- 需人工复核项:'
        foreach ($item in $script:Warns) {
            Add-Line "  - $item"
        }
    }
    $verdict = if ($script:Fails.Count -eq 0) { 'PASS' } else { 'FAIL' }
    Add-Line "- 自动检查结论: $verdict"
    Add-Line '- 说明: 本脚本不替代手工条目 FR/CM 与性能中位数评审；完整回归判定按 `JD-GUI回归验证基准与测试条目.md`。'

    $header = @(
        '# JD-GUI 回归验证自动检查报告',
        '',
        "- 时间: $(Get-Date -Format 'yyyy-MM-dd HH:mm:ss')",
        "- 工作区: $root",
        "- 基线: $($script:Baseline.baseline)（JD-GUI $($script:Baseline.version)，JD-Core $($script:Baseline.jdCoreVersion)）",
        "- 参数: SkipBuild=$SkipBuild SkipPackage=$SkipPackage SkipStaticScan=$SkipStaticScan Clean=$Clean",
        ''
    )
    Set-Content -Path $summaryPath -Value ($header + $script:Lines) -Encoding UTF8
    return $verdict
}

Add-Line '# JD-GUI 回归验证自动检查过程'
Add-Line ''
Add-Line '## 1. 环境与版本'
Add-Line ''

$version = (Get-Content -Raw -Encoding UTF8 (Join-Path $root 'VERSION')).Trim()
$jarPath = Join-Path $root "build\libs\jd-gui-$version.jar"
Add-Line "- VERSION: $version"
if ($version -ne [string]$script:Baseline.version) {
    Add-Warn "VERSION=$version 与冻结基线版本 $($script:Baseline.version) 不同；版本升级时需同步更新基线文档与 regression-baseline.json"
}

$commit = (& git -C $root rev-parse --short HEAD 2>$null)
$branch = (& git -C $root rev-parse --abbrev-ref HEAD 2>$null)
if ($branch) {
    $dirtyCount = @(& git -C $root status --porcelain 2>$null).Count
    Add-Line "- Git: $branch @ $commit，未提交变更 $dirtyCount 项"
}

$javaHome = $env:JAVA_HOME
$hasJava = $false
$javaMajor = ''
if ($javaHome -and (Test-Path -Path (Join-Path $javaHome 'bin\java.exe') -PathType Leaf)) {
    $hasJava = $true
    $javaExe = Join-Path $javaHome 'bin\java.exe'
    $javaVersionLine = (& $javaExe -version 2>&1 | Select-Object -First 1 | Out-String).Trim()
    Add-Line "- JAVA_HOME: $javaHome"
    Add-Line "- Java: $javaVersionLine"
    if ($javaVersionLine -match 'version "(\d+)') {
        $javaMajor = $Matches[1]
    }
    if ($javaMajor -and ($javaMajor -ne [string]$script:Baseline.javaMajor)) {
        Add-Warn "当前 JDK major=$javaMajor 与冻结基线 major=$($script:Baseline.javaMajor) 不同；请按新阶段基线复核所有指标"
    }
} else {
    Add-Fail 'JAVA_HOME 未设置或无效（未找到 bin\java.exe），无法执行 Gradle 构建与静态扫描'
}

Add-Line ''
Add-Line '## 2. 构建与测试'
Add-Line ''

if (-not $SkipBuild) {
    if (-not $hasJava) {
        Add-Fail '跳过 Gradle 构建：JAVA_HOME 无效'
    } else {
        $running = @(Get-Process -Name 'JD-GUI' -ErrorAction SilentlyContinue)
        if ($running.Count -gt 0) {
            Add-Warn "检测到运行中的 JD-GUI.exe（PID: $($running.Id -join ', ')）；如 clean/packageWindows 失败请先关闭"
        }
        $tasks = @()
        if ($Clean) {
            $tasks += 'clean'
        }
        $tasks += 'test', 'jar'
        if (-not $SkipPackage) {
            $tasks += 'packageWindows'
        }
        $gradleLog = Join-Path $reportDir "gradle-$stamp.log"
        Add-Line "- 执行: .\gradlew.bat --console=plain $($tasks -join ' ')"
        & (Join-Path $root 'gradlew.bat') --console=plain @tasks *> $gradleLog
        $buildExit = $LASTEXITCODE
        Add-Line "- Gradle 日志: $gradleLog"
        if ($buildExit -ne 0) {
            Add-Fail "Gradle 构建失败（exit=$buildExit）"
            Add-Line '- Gradle 日志末尾:'
            Get-Content -Path $gradleLog -Tail 25 -ErrorAction SilentlyContinue | ForEach-Object { Add-Line "    $_" }
        } else {
            Add-Pass "Gradle 构建成功: $($tasks -join ' ')"
        }
    }
} else {
    Add-Line '- 已指定 -SkipBuild：复用现有测试结果与构建产物'
}

Add-Line ''
Add-Line '## 3. 自动化测试结果'
Add-Line ''

$xmlFiles = @()
foreach ($module in @('app', 'services')) {
    $testDir = Join-Path $root "$module\build\test-results\test"
    if (Test-Path -Path $testDir -PathType Container) {
        $xmlFiles += @(Get-ChildItem -Path $testDir -Filter 'TEST-*.xml' -File)
    }
}

$passedTests = @{}
$failedTests = @()
$skippedTests = @()
$totalTests = 0

foreach ($file in $xmlFiles) {
    [xml]$doc = Get-Content -Raw -Encoding UTF8 $file.FullName
    $suite = $doc.testsuite
    if (-not $suite) {
        continue
    }
    foreach ($tc in @($suite.testcase)) {
        if (-not $tc) {
            continue
        }
        $totalTests++
        $key = "$($tc.classname)#$($tc.name)"
        if ($tc.failure -or $tc.error) {
            $failedTests += $key
        } elseif ($tc.skipped) {
            $skippedTests += $key
        } else {
            $passedTests[$key] = $true
        }
    }
}

Add-Line "- JUnit XML: $($xmlFiles.Count) 个文件，测试总数 $totalTests（通过 $($passedTests.Count)，失败/错误 $($failedTests.Count)，跳过 $($skippedTests.Count)）"
if ($xmlFiles.Count -eq 0) {
    Add-Fail '未找到 JUnit 测试结果 XML；请先执行 test（不要同时指定 -SkipBuild）'
}
if ($totalTests -lt [int]$script:Baseline.testCount) {
    Add-Fail "自动化测试数 $totalTests 少于基线 $($script:Baseline.testCount)"
} else {
    Add-Pass "自动化测试数 $totalTests >= 基线 $($script:Baseline.testCount)"
}
if ($failedTests.Count -gt 0) {
    Add-Fail "测试失败/错误: $($failedTests -join '; ')"
} else {
    Add-Pass '无失败/错误测试'
}
if ($skippedTests.Count -gt 0) {
    Add-Fail "存在被跳过的测试（不可视为通过）: $($skippedTests -join '; ')"
} else {
    Add-Pass '无跳过测试'
}

$requiredTests = @($script:Baseline.requiredTests)
$missingRequired = @($requiredTests | Where-Object { -not $passedTests.ContainsKey($_) })
if ($missingRequired.Count -gt 0) {
    Add-Fail "基线测试缺失或未通过（$($missingRequired.Count) 项）: $($missingRequired -join '; ')"
} else {
    Add-Pass "基线要求的 $($requiredTests.Count) 项测试全部通过"
}

Add-Line ''
Add-Line '## 4. dem.war 基准指标输出'
Add-Line ''

$metricLines = @()
$demXml = $xmlFiles | Where-Object { $_.Name -like '*DemWarIntegrationTest*' } | Select-Object -First 1
if ($demXml) {
    [xml]$demDoc = Get-Content -Raw -Encoding UTF8 $demXml.FullName
    $sysOutNode = $demDoc.SelectSingleNode('//testsuite/system-out')
    if ($sysOutNode) {
        $metricLines = @($sysOutNode.InnerText -split "`r?`n" | Where-Object { $_ -match '^\[dem\.war\]|^\[repeat\]' })
    }
}
if ($metricLines.Count -gt 0) {
    foreach ($line in $metricLines) {
        Add-Line "- $($line.Trim())"
    }
    Set-Content -Path (Join-Path $reportDir "demwar-metrics-$stamp.txt") -Value $metricLines -Encoding UTF8
} else {
    Add-Warn '未提取到 [dem.war]/[repeat] 指标行（请检查 DemWarIntegrationTest 是否实际执行）'
}

Add-Line ''
Add-Line '## 5. 固定语料 dem.war 校验'
Add-Line ''

$demWarPath = Join-Path $root 'dem.war'
if (-not (Test-Path -Path $demWarPath -PathType Leaf)) {
    Add-Fail "未找到固定语料: $demWarPath（官方回归要求使用与基线相同 SHA-256 的 dem.war）"
} else {
    $demWarItem = Get-Item -Path $demWarPath
    $demWarHash = (Get-FileHash -Path $demWarPath -Algorithm SHA256).Hash
    Add-Line "- size=$($demWarItem.Length)（基线 $($script:Baseline.demWar.size)）"
    Add-Line "- sha256=$demWarHash"
    if (($demWarItem.Length -eq [long]$script:Baseline.demWar.size) -and ($demWarHash -eq [string]$script:Baseline.demWar.sha256)) {
        Add-Pass 'dem.war 大小与 SHA-256 与基线一致'
    } else {
        Add-Warn "dem.war 与基线语料不一致（基线 size=$($script:Baseline.demWar.size)，sha256=$($script:Baseline.demWar.sha256)）；语料变化后类型计数/性能数值不可直接与基线比较，必须重新建立基线"
    }
}

Add-Line ''
Add-Line '## 6. JAR 产物校验'
Add-Line ''

if (-not (Test-Path -Path $jarPath -PathType Leaf)) {
    Add-Fail "未找到 JAR: $jarPath"
} else {
    $jarItem = Get-Item -Path $jarPath
    $jarHash = (Get-FileHash -Path $jarPath -Algorithm SHA256).Hash
    Add-Line "- path=build/libs/jd-gui-$version.jar size=$($jarItem.Length) sha256=$jarHash"
    if (($jarHash -eq [string]$script:Baseline.jar.sha256) -and ($jarItem.Length -eq [long]$script:Baseline.jar.size)) {
        Add-Pass 'JAR 指纹与冻结基线完全一致'
    } else {
        Add-Warn "JAR 指纹/大小与冻结基线不同（基线 size=$($script:Baseline.jar.size)，sha256=$($script:Baseline.jar.sha256)）；如为本次迭代变更请记录新指纹，如未改代码需排查构建差异"
    }

    Add-Type -AssemblyName System.IO.Compression.FileSystem
    $zip = $null
    try {
        $zip = [System.IO.Compression.ZipFile]::OpenRead($jarPath)

        $manifestEntry = $zip.GetEntry('META-INF/MANIFEST.MF')
        if (-not $manifestEntry) {
            Add-Fail 'JAR 缺少 META-INF/MANIFEST.MF'
        } else {
            $reader = New-Object System.IO.StreamReader($manifestEntry.Open(), [System.Text.Encoding]::UTF8)
            $manifest = $reader.ReadToEnd()
            $reader.Dispose()

            if ($manifest -match '(?m)^Main-Class:\s*org\.jd\.gui\.App\s*$') {
                Add-Pass 'Manifest Main-Class=org.jd.gui.App'
            } else {
                Add-Fail 'Manifest Main-Class 不是 org.jd.gui.App'
            }
            if ($manifest -match '(?m)^SplashScreen-Image:\s*\S+') {
                Add-Pass 'Manifest 包含 SplashScreen-Image'
            } else {
                Add-Fail 'Manifest 缺少 SplashScreen-Image'
            }
            if ($manifest -match ("(?m)^JD-GUI-Version:\s*" + [regex]::Escape($version) + "\s*$")) {
                Add-Pass "Manifest JD-GUI-Version=$version 与 VERSION 一致"
            } else {
                Add-Fail "Manifest JD-GUI-Version 与 VERSION($version) 不一致"
            }
            if ($manifest -match '(?m)^JD-Core-Version:\s*(\S+)') {
                $jdCoreVersion = $Matches[1]
                Add-Line "- Manifest JD-Core-Version=$jdCoreVersion"
                if ($jdCoreVersion -ne [string]$script:Baseline.jdCoreVersion) {
                    Add-Warn "JD-Core 版本 $jdCoreVersion 与基线 $($script:Baseline.jdCoreVersion) 不同；需按新依赖重新评估已知限制与测试"
                }
            } else {
                Add-Fail 'Manifest 缺少 JD-Core-Version'
            }
        }

        $spiEntries = @($zip.Entries | Where-Object { $_.FullName -like 'META-INF/services/*' -and $_.Length -gt 0 })
        Add-Line "- SPI 描述文件数=$($spiEntries.Count)（基线 $($script:Baseline.spiFiles)）"
        if ($spiEntries.Count -lt [int]$script:Baseline.spiFiles) {
            Add-Fail "SPI 描述文件数 $($spiEntries.Count) 少于基线 $($script:Baseline.spiFiles)"
        } else {
            Add-Pass "SPI 描述文件数 $($spiEntries.Count) >= 基线 $($script:Baseline.spiFiles)"
        }

        $missingProviders = @()
        foreach ($spiEntry in $spiEntries) {
            $spiReader = New-Object System.IO.StreamReader($spiEntry.Open(), [System.Text.Encoding]::UTF8)
            $spiContent = $spiReader.ReadToEnd()
            $spiReader.Dispose()
            foreach ($rawLine in ($spiContent -split "`r?`n")) {
                $line = $rawLine.Trim()
                if ($line -and (-not $line.StartsWith('#'))) {
                    $classEntry = $line.Replace('.', '/') + '.class'
                    if (-not $zip.GetEntry($classEntry)) {
                        $missingProviders += "$($spiEntry.Name) -> $line"
                    }
                }
            }
        }
        if ($missingProviders.Count -gt 0) {
            Add-Fail "SPI provider 类缺失: $($missingProviders -join '; ')"
        } else {
            Add-Pass '所有 SPI provider 类均存在于 JAR 中'
        }

        $moduleInfoCount = @($zip.Entries | Where-Object { $_.FullName -match '(^|/)module-info\.class$' }).Count
        if ($moduleInfoCount -eq 0) {
            Add-Pass 'fat JAR 不含 module-info.class'
        } else {
            Add-Fail "fat JAR 含 module-info.class: $moduleInfoCount 个"
        }

        $signatureCount = @($zip.Entries | Where-Object { $_.FullName -match '^META-INF/.*\.(SF|DSA|RSA|EC)$' }).Count
        if ($signatureCount -eq 0) {
            Add-Pass 'fat JAR 不含签名文件'
        } else {
            Add-Fail "fat JAR 含签名文件: $signatureCount 个"
        }
    } catch {
        Add-Fail "JAR 校验异常: $($_.Exception.Message)"
    } finally {
        if ($zip) {
            $zip.Dispose()
        }
    }
}

Add-Line ''
Add-Line '## 7. app-image 校验'
Add-Line ''

if ($SkipPackage) {
    Add-Warn '已指定 -SkipPackage：跳过 app-image 校验'
} else {
    $exePath = Join-Path $root 'build\jpackage\JD-GUI\JD-GUI.exe'
    if (-not (Test-Path -Path $exePath -PathType Leaf)) {
        Add-Fail "未找到 app-image 启动器: $exePath（请执行 packageWindows）"
    } else {
        $exeItem = Get-Item -Path $exePath
        $exeVersionInfo = $exeItem.VersionInfo
        Add-Line "- exe size=$($exeItem.Length) FileVersion=$($exeVersionInfo.FileVersion) ProductVersion=$($exeVersionInfo.ProductVersion)"
        if (($exeVersionInfo.FileVersion -eq $version) -and ($exeVersionInfo.ProductVersion -eq $version)) {
            Add-Pass "exe 版本资源为 $version"
        } else {
            Add-Fail "exe 版本资源与 VERSION($version) 不一致: FileVersion=$($exeVersionInfo.FileVersion)，ProductVersion=$($exeVersionInfo.ProductVersion)"
        }

        $releaseFile = Join-Path $root 'build\jpackage\JD-GUI\runtime\release'
        if (Test-Path -Path $releaseFile -PathType Leaf) {
            $releaseText = Get-Content -Raw -Encoding UTF8 $releaseFile
            if ($releaseText -match 'JAVA_VERSION="([^"]+)"') {
                $imageJava = $Matches[1]
                Add-Line "- runtime JAVA_VERSION=$imageJava"
                if ($javaMajor -and ($imageJava -notlike "$javaMajor.*")) {
                    Add-Warn "app-image 内置 Java $imageJava 与当前环境 major=$javaMajor 不一致"
                } else {
                    Add-Pass "app-image 内置 Java $imageJava 与当前环境 major 匹配"
                }
            } else {
                Add-Fail 'runtime/release 缺少 JAVA_VERSION'
            }
        } else {
            Add-Fail '未找到 build/jpackage/JD-GUI/runtime/release'
        }

        $embeddedJar = Join-Path $root "build\jpackage\JD-GUI\app\jd-gui-$version.jar"
        if (-not (Test-Path -Path $embeddedJar -PathType Leaf)) {
            Add-Fail "app-image 内缺少 app/jd-gui-$version.jar"
        } elseif (Test-Path -Path $jarPath -PathType Leaf) {
            $embeddedHash = (Get-FileHash -Path $embeddedJar -Algorithm SHA256).Hash
            $builtHash = (Get-FileHash -Path $jarPath -Algorithm SHA256).Hash
            if ($embeddedHash -eq $builtHash) {
                Add-Pass 'app-image 内置 JAR 与 build/libs JAR 哈希一致'
            } else {
                Add-Fail "app-image 内置 JAR 与 build/libs JAR 不一致: $embeddedHash vs $builtHash"
            }
        }

        $imageFiles = @(Get-ChildItem -Path (Join-Path $root 'build\jpackage\JD-GUI') -Recurse -File)
        $imageSizeMB = [math]::Round((($imageFiles | Measure-Object -Property Length -Sum).Sum / 1MB), 1)
        Add-Line "- app-image files=$($imageFiles.Count) size=${imageSizeMB}MB（基线 $($script:Baseline.appImage.files) 个 / $($script:Baseline.appImage.sizeMB)MB）"
    }
}

Add-Line ''
Add-Line '## 8. 静态兼容扫描'
Add-Line ''

if ($SkipStaticScan) {
    Add-Warn '已指定 -SkipStaticScan：跳过 jdeps/jdeprscan'
} elseif (-not $hasJava) {
    Add-Warn 'JAVA_HOME 无效：跳过 jdeps/jdeprscan'
} elseif (-not (Test-Path -Path $jarPath -PathType Leaf)) {
    Add-Warn 'JAR 不存在：跳过 jdeps/jdeprscan'
} else {
    $jdkBin = Join-Path $javaHome 'bin'
    $jdeps = Join-Path $jdkBin 'jdeps.exe'
    if (-not (Test-Path -Path $jdeps -PathType Leaf)) {
        $jdeps = Join-Path $jdkBin 'jdeps'
    }
    $jdeprscan = Join-Path $jdkBin 'jdeprscan.exe'
    if (-not (Test-Path -Path $jdeprscan -PathType Leaf)) {
        $jdeprscan = Join-Path $jdkBin 'jdeprscan'
    }
    $release = if ($javaMajor -and ($javaMajor -ne '1')) { $javaMajor } else { [string]$script:Baseline.javaMajor }

    if (-not (Test-Path -Path $jdeps -PathType Leaf)) {
        Add-Warn '未找到 jdeps，跳过 jdeps 扫描'
    } else {
        $depsLog = Join-Path $reportDir "jdeps-$stamp.txt"
        & $jdeps --multi-release $release --ignore-missing-deps --recursive $jarPath *> $depsLog
        $depsExit = $LASTEXITCODE
        if ($depsExit -ne 0) {
            Add-Warn "jdeps 执行失败（exit=$depsExit），日志: $depsLog"
        } else {
            $depsText = Get-Content -Raw -Encoding UTF8 $depsLog -ErrorAction SilentlyContinue
            $jarName = Split-Path -Leaf $jarPath
            $modules = @([regex]::Matches($depsText, "(?m)^\s*" + [regex]::Escape($jarName) + "\s*->\s*([\w.]+)\s*$") |
                ForEach-Object { $_.Groups[1].Value } | Sort-Object -Unique)
            Add-Line "- jdeps 模块依赖: $($modules -join ', ')"
            $baselineModules = @($script:Baseline.jdepsModules | Sort-Object)
            if (($modules -join ',') -eq ($baselineModules -join ',')) {
                Add-Pass 'jdeps 顶层模块依赖与基线一致'
            } else {
                Add-Warn "jdeps 模块依赖与基线不同（基线: $($baselineModules -join ', ')）；如引入新依赖需登记"
            }

            $internalLog = Join-Path $reportDir "jdeps-internals-$stamp.txt"
            & $jdeps --jdk-internals $jarPath *> $internalLog
            $internalExit = $LASTEXITCODE
            $internalLines = @(Get-Content -Path $internalLog -ErrorAction SilentlyContinue | Where-Object { $_.Trim() -ne '' })
            if ($internalExit -ne 0) {
                Add-Warn "jdeps --jdk-internals 执行失败（exit=$internalExit）"
            } elseif ($internalLines.Count -gt 0) {
                Add-Fail "检测到 JDK 内部 API 使用（$($internalLines.Count) 行）: $($internalLines -join '; ')"
            } else {
                Add-Pass 'jdeps --jdk-internals 无输出（未使用 JDK 内部 API）'
            }
        }
    }

    if (-not (Test-Path -Path $jdeprscan -PathType Leaf)) {
        Add-Warn '未找到 jdeprscan，跳过 forRemoval 扫描'
    } else {
        $deprLog = Join-Path $reportDir "jdeprscan-$stamp.txt"
        & $jdeprscan --release $release --for-removal $jarPath *> $deprLog
        $deprExit = $LASTEXITCODE
        if ($deprExit -ne 0) {
            Add-Warn "jdeprscan 执行失败（exit=$deprExit），日志: $deprLog"
        } else {
            $removalLines = @(Get-Content -Path $deprLog -ErrorAction SilentlyContinue | Where-Object { $_ -match 'forRemoval=true' })
            $knownLines = @($removalLines | Where-Object { $_ -match 'AccessControlException' })
            $otherLines = @($removalLines | Where-Object { $_ -notmatch 'AccessControlException' })
            Add-Line "- jdeprscan forRemoval 行数=$($removalLines.Count)（已知 AccessControlException=$($knownLines.Count)，其他=$($otherLines.Count)）"
            if ($otherLines.Count -gt 0) {
                Add-Warn "发现新的 forRemoval 告警，请人工复核: $($otherLines -join '; ')"
            } elseif ($knownLines.Count -gt 0) {
                Add-Pass 'forRemoval 告警仅来自已知 RSyntaxTextArea AccessControlException（基线例外）'
            } else {
                Add-Pass 'jdeprscan forRemoval 无告警'
            }
        }
    }
}

$verdict = Write-Summary
Write-Host "Final: $verdict"
if ($verdict -eq 'PASS') {
    exit 0
}
exit 1
