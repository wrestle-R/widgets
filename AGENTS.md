# Widgets agent guidance

## Android emulator

Use the laptop's `THE_Emulator` for Widgets. Pingly uses the same emulator. Reserve it in a dedicated PTY before attaching or booting.

```bash
"$HOME/.agents/skills/mobile-development-rdp/scripts/reserve-emulator" reserve Widgets 45
```

Wait for the reservation message, then check T3 for an active owner before opening the device. Use the bound T3 device command for UI interaction. Close your device panel before pressing Enter in the reservation PTY. The helper's `status` command shows the current lock owner.
