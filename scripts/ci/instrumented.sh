#!/usr/bin/env bash
# Run the tests in src/androidTest that need a device, on the emulator emulator-smoke.sh just used.
#
# Every class listed can fail the job. No workflow ran src/androidTest before 2026-12-22, so a class
# not listed here has not been run in this repository: expect to fix it before adding it.
#
# The development sandbox cannot read CI logs, only annotations, and a step keeps about ten of
# each kind. Hence one line per class, collected in artifacts/instrumented.txt for the workflow's
# own report step.
set -u

NS="tribixbite.cleverkeys"
PKG="$NS.debug"
RUNNER="$PKG.test/androidx.test.runner.AndroidJUnitRunner"
OUT="${OUT:-artifacts}"
RES="$OUT/instrumented.txt"
mkdir -p "$OUT"; : > "$RES"

CLASSES=(
  LiveKeyboardInstrumentedTest DictationInstrumentedTest
  ClipboardMediaDatabaseTest ClipboardDatabaseTest ClipboardDatabaseV5MigrationTest
  ClipboardPaneTintTest ClipboardThemeColorTest ContentPaneGapTest EmojiSearchTest
  DictionaryManagerTest DirectBootInstrumentedTest BackspaceUndoInstrumentedTest
)

note() { printf '%s\n' "$1" | tr '\r' ' ' | cut -c1-900 | tee -a "$RES"; }

APP=$(find build/outputs/apk/debug -name '*x86_64*.apk' 2>/dev/null | head -1)
TEST=$(find build/outputs/apk/androidTest -name '*.apk' 2>/dev/null | head -1)
if [ -z "$APP" ] || [ -z "$TEST" ]; then
  note "FAIL setup: app='${APP:-none}' test='${TEST:-none}' -- the test APK did not build"
  exit 1
fi
for apk in "$APP" "$TEST"; do
  if ! adb install -r -g "$apk" > "$OUT/install-instrumented.log" 2>&1; then
    note "FAIL setup: could not install $apk: $(tail -c 300 "$OUT/install-instrumented.log" | tr '\n' ' ')"
    exit 1
  fi
done

# 0 only when the class ran to the end with tests in it and none failed.
run_class() {
  local class="$1" log="$OUT/instr-$1.log" rc ran why
  timeout 180 adb shell am instrument -w -r -e class "$NS.$class" "$RUNNER" > "$log" 2>&1; rc=$?
  ran=$(grep -oE '^OK \([0-9]+ tests?\)' "$log" | head -1 | tr -d '\r')
  if [ -n "$ran" ] && [ "$ran" != "OK (0 tests)" ]; then
    note "PASS $class: $ran"
    return 0
  fi
  # Each failure as "test: first line of its stack".
  why=$(tr -d '\r' < "$log" | awk '
    /^INSTRUMENTATION_STATUS: test=/ { sub(/^INSTRUMENTATION_STATUS: test=/, ""); test = $0 }
    /^INSTRUMENTATION_STATUS: stack=/ { sub(/^INSTRUMENTATION_STATUS: stack=/, ""); printf "%s: %s | ", test, substr($0, 1, 420) }
    /^INSTRUMENTATION_RESULT: (shortMsg|longMsg)=/ { printf "%s | ", $0 }
    /^INSTRUMENTATION_FAILED/ { printf "%s | ", $0 }')
  [ "$rc" -eq 124 ] && why="timed out after 180 s | $why"
  note "FAIL $class: $(grep -oE '^Tests run: .*' "$log" | tr -d '\r') ${why:-$(tail -c 300 "$log" | tr '\n' ' ')}"
  return 1
}

failed=0
for c in "${CLASSES[@]}"; do run_class "$c" || failed=$((failed + 1)); done

note "RESULT classes failed: $failed of ${#CLASSES[@]}"
[ "$failed" -eq 0 ]
