# QuickCode

**QuickCode** (`dev.quickcode.mobile`) is an original, phone-first AI Voice & Automation Studio for Android, built from scratch by synthesizing the strongest architectural ideas from **AntiGem**, **iCode**, and **OpenClaw** with QuickCode's own **Intent-Routed Universal MCP Brain**.

## Key Original Capabilities

1. **Zero-API Live Voice Hub (`agy --hub` + Instant Device Fallback):**
   - Full-duplex audio pipeline (`MODE_IN_COMMUNICATION`, hardware AEC, instant barge-in) supporting Google-OAuth `agy --hub /voice/ws` as well as zero-config on-device speech recognition + TTS for immediate offline testing.
2. **Universal MCP Brain (`quickcode-agentd`):**
   - A single Go daemon (`agentd/`) exposing `/mcp` (JSON-RPC 2.0) so one voice session can delegate tasks to **Antigravity (`agy`)**, **OpenCode**, **Claude Code**, **Codex**, and **DeepSeek Harness (`dsh`)**, trigger **Phone Control**, run **Browser JS**, and send **Channel Alerts**.
3. **3-Layer Smart Phone Automation:**
   - **Internal Layer:** Zero-screenshot `PackageManager` lookup, Intent launching, and Clipboard access.
   - **Accessibility UI Layer (`Find → Act → Prove`):** Live node tree numbering, `ACTION_FOCUS` + text verification, plus a `TYPE_ACCESSIBILITY_OVERLAY` mini-orb.
   - **Virtual Screen (`vscreen`):** Off-screen `VirtualDisplay` surface for background UI tasks.
4. **OpenClaw-Inspired Channel Bridge & Worked Feed:**
   - Built-in Telegram / Webhook notification bridge in `agentd` and collapsible `Worked` summary cards in the Hub feed.
5. **Studio Tab (Browser + Shell + Workspace):**
   - Live in-app WebView with JS execution, local shell runner, and app-private workspace file manager.
