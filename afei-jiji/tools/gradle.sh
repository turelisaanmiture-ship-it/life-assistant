#!/usr/bin/env bash
set -euo pipefail
PROJECT_ROOT="$(cd "$(dirname "$0")/.." && pwd)"
export JAVA_HOME="$PROJECT_ROOT/.android-dev/tools/jdk-21"
export ANDROID_HOME="$PROJECT_ROOT/.android-dev/tools/android-sdk"
export ANDROID_SDK_ROOT="$ANDROID_HOME"
export GRADLE_USER_HOME="$PROJECT_ROOT/.android-dev/gradle"
export PATH="$JAVA_HOME/bin:$PATH"
if [[ "$*" == *testDebugUnitTest* ]]; then
    python3 "$PROJECT_ROOT/tools/bootstrap_speech.py" --host
else
    python3 "$PROJECT_ROOT/tools/bootstrap_speech.py"
fi
cd "$PROJECT_ROOT/android-app"
if [[ "${AFEI_CLOUD_BUILD:-0}" == "1" ]]; then
    python3 "$PROJECT_ROOT/tools/maven_proxy.py" > "$PROJECT_ROOT/.android-dev/maven-proxy.log" 2>&1 &
    afei_maven_proxy_pid=$!
    trap 'kill "$afei_maven_proxy_pid" 2>/dev/null || true' EXIT
    export AFEI_MAVEN_PROXY=http://127.0.0.1:8767
    "$PROJECT_ROOT/.android-dev/tools/gradle-9.6.0/bin/gradle" --no-daemon "$@"
else
    exec "$PROJECT_ROOT/.android-dev/tools/gradle-9.6.0/bin/gradle" --no-daemon "$@"
fi
