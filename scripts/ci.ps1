# CatDad Jr - CI entry point for Windows (docs/specs/00-shared-platform.md section 13, WP-C01).
# Same three steps as scripts/ci.sh; works in Windows PowerShell 5.1 and PowerShell 7.
#
#   powershell -File scripts\ci.ps1 [extra Gradle arguments]
#   (add -ExecutionPolicy Bypass to that one call if Windows blocks local scripts)
#
# Step 1  build-logic tests: unit tests of the security checkers, TestKit builds with planted
#         violations (INTERNET, exported receiver, okhttp, backup rules without the parental.pb
#         exclusion, ...) and strict plugin validation.
# Step 2  check catdadSecurityReport: unit tests, lint (security lints are fatal) and the security
#         checks of every variant of every module; prints the security reports.
# Step 3  assembleRelease bundleRelease: R8, the release security check, lintVitalRelease and the
#         package check of the final APK and AAB (catdadPackageCheckRelease{Apk,Bundle}).
#
# The script fails when gradle\verification-metadata.xml changed during the run (WP-C01 review L4):
# a run must never write its own trust anchors. Updating it is a separate, reviewed step
# (docs/build/README.md, "Updating dependency verification").
#
# Steps 2 and 3 are separate Gradle runs on purpose: when "check" and "assembleRelease" share one run,
# AGP skips lintVitalRelease, and code that exists only in a release source set would not be linted.
#
# Every step runs with strict dependency verification and the configuration cache (gradle.properties).
# The script changes no user or system setting: JAVA_HOME and the console encoding are changed for
# this run only and put back at the end. Details: docs/build/README.md.
#
# Never "fix" a red build by weakening a check (docs/agents/SUBAGENT-BRIEFING.md section 1.10).

$ErrorActionPreference = 'Stop'

$repoRoot = Split-Path -Parent $PSScriptRoot
$gradlew = Join-Path $repoRoot 'gradlew.bat'
$savedJavaHome = $env:JAVA_HOME
$savedEncoding = [Console]::OutputEncoding
$exitCode = 1
$metadata = Join-Path $repoRoot 'gradle\verification-metadata.xml'

function Get-MetadataHash {
    if (Test-Path -LiteralPath $metadata -PathType Leaf) { (Get-FileHash -LiteralPath $metadata -Algorithm SHA256).Hash } else { 'missing' }
}

$steps = @(
    @{ Name = 'build-logic tests (:build-logic:convention:check)'; Tasks = @(':build-logic:convention:check') },
    @{ Name = 'check catdadSecurityReport'; Tasks = @('check', 'catdadSecurityReport') },
    @{ Name = 'assembleRelease bundleRelease'; Tasks = @('assembleRelease', 'bundleRelease') }
)

try {
    # The failure messages cite spec sections with the section sign; show them correctly.
    # (Setting the encoding fails when there is no console, for example on some CI runners: ignore.)
    try { [Console]::OutputEncoding = [System.Text.Encoding]::UTF8 } catch { }

    # A JAVA_HOME that points at the JDK's bin directory is a common mistake and makes gradlew stop
    # with "JAVA_HOME is set to an invalid directory". Correct it for this run only.
    if ($env:JAVA_HOME) {
        $javaHome = $env:JAVA_HOME.TrimEnd('\', '/')
        if ((Split-Path -Leaf $javaHome) -eq 'bin') {
            $candidate = Split-Path -Parent $javaHome
            if (Test-Path (Join-Path $candidate 'bin\java.exe')) {
                Write-Host "ci: JAVA_HOME points at a bin directory; using $candidate for this run only."
                $env:JAVA_HOME = $candidate
            }
        }
    }

    $gradleArgs = @('--console=plain')
    # CI machines are single-use: no daemon left behind.
    if ($env:CI) { $gradleArgs += '--no-daemon' }

    foreach ($arg in $args) {
        if ("$arg" -like '--write-verification-metadata*' -or "$arg" -ceq '-M') {
            throw 'ci: --write-verification-metadata is not a CI step; see docs/build/README.md.'
        }
    }
    $metadataBefore = Get-MetadataHash

    Push-Location $repoRoot
    try {
        $number = 0
        foreach ($step in $steps) {
            $number++
            Write-Host "ci: step $number/$($steps.Count) - $($step.Name)"
            $tasks = $step.Tasks
            & $gradlew @gradleArgs @tasks @args
            $exitCode = $LASTEXITCODE
            if ($exitCode -ne 0) { break }
        }
    } finally {
        Pop-Location
        $metadataAfter = Get-MetadataHash
        if ($metadataAfter -ne $metadataBefore) {
            Write-Host "ci: FAILED - gradle\verification-metadata.xml changed during the run ($metadataBefore -> $metadataAfter)."
            Write-Host 'ci: a CI run must not write dependency verification metadata (00-shared-platform section 9.5).'
            $exitCode = 1
        }
    }
    if ($exitCode -eq 0) { Write-Host 'ci: all checks passed.' } else { Write-Host "ci: FAILED (exit code $exitCode)." }
} finally {
    $env:JAVA_HOME = $savedJavaHome
    try { [Console]::OutputEncoding = $savedEncoding } catch { }
}
exit $exitCode
