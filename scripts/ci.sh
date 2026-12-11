#!/usr/bin/env bash
# CatDad Jr - CI entry point (docs/specs/00-shared-platform.md §13, WP-C01: "A CI script runs all checks").
#
#   bash scripts/ci.sh [extra Gradle arguments]
#
# Step 1  build-logic tests: unit tests of the security checkers, TestKit builds with planted
#         violations (INTERNET, exported receiver, okhttp, backup rules without the parental.pb
#         exclusion, ...) and strict plugin validation.
# Step 2  check catdadSecurityReport: unit tests, lint (security lints are fatal) and the security
#         checks of every variant of every module; prints the security reports.
# Step 3  assembleRelease bundleRelease: R8, the release security check, lintVitalRelease and the
#         package check of the final APK and AAB (catdadPackageCheckRelease{Apk,Bundle}).
#
# The script fails when gradle/verification-metadata.xml changed during the run (WP-C01 review L4):
# a run must never write its own trust anchors. Updating it is a separate, reviewed step
# (docs/build/README.md, "Updating dependency verification").
#
# Steps 2 and 3 are separate Gradle runs on purpose: when `check` and `assembleRelease` share one run,
# AGP skips lintVitalRelease, and code that exists only in a release source set would not be linted.
#
# Every step runs with strict dependency verification and the configuration cache (gradle.properties).
# The script changes nothing outside the repository. Requirements: a JDK 21+ in JAVA_HOME (or `java`
# on PATH) and the Android SDK in ANDROID_HOME (or local.properties). Details: docs/build/README.md.
#
# Never "fix" a red build by weakening a check (docs/agents/SUBAGENT-BRIEFING.md §1.10).

set -euo pipefail
cd "$(dirname "${BASH_SOURCE[0]}")/.."

# A JAVA_HOME that points at the JDK's bin directory is a common mistake and makes gradlew stop with
# "JAVA_HOME is set to an invalid directory". Correct it for this process only.
if [ -n "${JAVA_HOME:-}" ]; then
  java_home="${JAVA_HOME//\\//}" # Windows separators to forward slashes
  java_home="${java_home%/}"
  if [ "${java_home##*/}" = "bin" ]; then
    candidate="${java_home%/bin}"
    if [ -x "$candidate/bin/java" ] || [ -x "$candidate/bin/java.exe" ]; then
      echo "ci: JAVA_HOME points at a bin directory; using $candidate for this run only." >&2
      export JAVA_HOME="$candidate"
    fi
  fi
fi

gradle_args=(--console=plain)
# CI machines are single-use: no daemon left behind.
if [ -n "${CI:-}" ]; then gradle_args+=(--no-daemon); fi

for arg in "$@"; do
  case "$arg" in
    --write-verification-metadata*|-M)
      echo "ci: FAILED - --write-verification-metadata is not a CI step; see docs/build/README.md." >&2
      exit 1 ;;
  esac
done

metadata=gradle/verification-metadata.xml
hash_metadata() {
  if [ ! -f "$metadata" ]; then echo missing; return; fi
  if command -v sha256sum >/dev/null 2>&1; then sha256sum "$metadata" | cut -d' ' -f1
  else shasum -a 256 "$metadata" | cut -d' ' -f1; fi
}
metadata_before="$(hash_metadata)"
check_metadata() {
  local after
  after="$(hash_metadata)"
  if [ "$after" != "$metadata_before" ]; then
    echo "ci: FAILED - $metadata changed during the run ($metadata_before -> $after)." >&2
    echo "ci: a CI run must not write dependency verification metadata (00-shared-platform §9.5)." >&2
    return 1
  fi
}
# Runs on every exit, also after a failed step.
finish() {
  local status=$?
  if ! check_metadata; then exit 1; fi
  if [ $status -eq 0 ]; then echo 'ci: all checks passed.'; fi
}
trap finish EXIT

echo "ci: step 1/3 - build-logic tests (:build-logic:convention:check)"
./gradlew "${gradle_args[@]}" :build-logic:convention:check "$@"

echo "ci: step 2/3 - check catdadSecurityReport"
./gradlew "${gradle_args[@]}" check catdadSecurityReport "$@"

echo "ci: step 3/3 - assembleRelease bundleRelease"
./gradlew "${gradle_args[@]}" assembleRelease bundleRelease "$@"

