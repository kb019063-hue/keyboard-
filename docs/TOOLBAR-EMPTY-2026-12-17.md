# The toolbar could not be emptied, and the picker offered a button that can never appear

*2026-12-17, item 41 of the audit.*

## 1. Removing the last button restored all seven defaults

The settings screen is an editor over one ordered list of command names, and every edit writes it
back with `ToolbarConfig.serialize`. Remove the last row and that list becomes empty, so the
preference was written as the **empty string** — which is the value `parse()` already uses for
"never configured":

```
parse("")  ->  DEFAULT_KEYS   // more_tools, undo, select_word, switch_clipboard, config,
                              // switch_gif, voice_typing
```

So the keyboard rebuilt the default seven buttons, while the settings screen — holding the list it
had just saved — showed its "no buttons yet" text. The row could not be emptied at all.

That was not the intended design: `KeyboardToolbar.applyFromConfig` computes
`enabledRow = config.toolbar_enabled && parsed.isNotEmpty()` and `applyVisibility()` honours it, so an
empty list already means "no toolbar row", and `toolbar_keys_empty` exists for exactly that screen
state. Only the *stored form* was missing.

**Fix:** an explicit stored value, `ToolbarConfig.NO_KEYS = "none"`. `serialize(emptyList())` writes
it, `parse` reads it back as `emptyList()`, and it is checked *before* the blank test. A blank or
absent preference still means "never configured" and still yields the defaults, so every upgraded
install keeps its buttons, and no command in the registry is named `none`.

## 2. The picker offered `removed`, which `parse` refuses

`ToolbarCommandPicker` listed `CommandRegistry.ALL_COMMANDS`, which includes the `removed`
placeholder — a valid short-swipe slot value ("blank this slot") that `ToolbarConfig` deliberately
filters out because it is meaningless as a button. Picking it closed the sheet and added nothing.

**Fix:** `ToolbarConfig.availableCommands()` (with `availableKeys()` derived from it) excludes
`removed`, and the picker uses it. The placeholder stays valid everywhere a slot value is stored.

## Guard

`ToolbarKeysPersistenceTest` states the contract between the screen and the parser:

- `serialize(emptyList())` is not the empty string, and `parse` of it is empty — emptying sticks;
- `null`, `""`, whitespace and an all-unknown value still produce `DEFAULT_KEYS`;
- every name `availableKeys()` offers survives `parse` as itself (the assertion that catches a
  `removed`-style dead entry), with no duplicates and no `NO_KEYS` collision;
- order round-trips and duplicates collapse.

## Registration

`ToolbarKeysPersistenceTest` is listed in `mockTestClasses` in `build.gradle`: it reaches
`CommandRegistry` through `ToolbarConfig.availableKeys()`, so it belongs with the registry-backed
tests that run against the android.jar stubs (and `TestRunnerListDriftTest` fails the suite for any
`*Test` class that no runner list mentions).
