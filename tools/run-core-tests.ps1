<#
  core 模块回归测试。

  为什么不用 gradlew :core:test：
  项目路径含中文（D:\程序\...），Gradle 的测试 worker 在解析 classpath 里的
  file: URL 时会失败，所有测试类报 ClassNotFoundException。
  这里照常编译，然后直接用 JUnitCore 跑，绕开 worker。

  用法：
    powershell -ExecutionPolicy Bypass -File tools\run-core-tests.ps1
#>
$ErrorActionPreference = 'Stop'
$root = Split-Path -Parent $PSScriptRoot
# 系统 JAVA_HOME 可能是 JDK 21，这里优先切到本机的 JDK 17
$jdk17 = 'C:\Program Files\Microsoft\jdk-17.0.21.103-hotspot'
if (Test-Path $jdk17) {
    $env:JAVA_HOME = $jdk17
}

Push-Location $root
try {
    & .\gradlew.bat :core:testClasses --console=plain
    if ($LASTEXITCODE -ne 0) {
        Write-Host '编译失败' -ForegroundColor Red
        exit 1
    }
} finally {
    Pop-Location
}

$mc = "$env:USERPROFILE\.gradle\caches\modules-2\files-2.1"
function Get-Jar($path, $filter) {
    (Get-ChildItem $path -Recurse -Filter $filter -EA SilentlyContinue | Select-Object -First 1).FullName
}
$junit = Get-Jar "$mc\junit\junit\4.13.2" 'junit-*.jar'
$hamcrest = Get-Jar "$mc\org.hamcrest\hamcrest-core\1.3" '*.jar'
$kotlin = Get-Jar "$mc\org.jetbrains.kotlin\kotlin-stdlib\2.2.0" 'kotlin-stdlib-*.jar'
$core = Join-Path $root 'core'
$cp = "$core\build\classes\kotlin\test;$core\build\classes\kotlin\main;$core\build\resources\test;$junit;$hamcrest;$kotlin"

$classes = @(
    'com.fbb.pickup.core.IBeaconParserTest',
    'com.fbb.pickup.core.BeaconTargetTest',
    'com.fbb.pickup.core.BindingMatcherTest',
    'com.fbb.pickup.core.RssiFilterTest',
    'com.fbb.pickup.core.DistanceModelTest',
    'com.fbb.pickup.core.ProximityStateMachineTest',
    'com.fbb.pickup.core.RealTraceReplayTest',
    'com.fbb.pickup.core.LooseParseTest'
)

Push-Location $core
try {
    & java -cp $cp org.junit.runner.JUnitCore $classes
    exit $LASTEXITCODE
} finally {
    Pop-Location
}
