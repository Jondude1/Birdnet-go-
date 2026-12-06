# BirdNET-Go Android — Family Mode Spec
*Jon's direction, 2026-12-05: family mode is GO. Governing requirement: as simple as possible for Jon's mother and aunt to connect and use. They install ONE app, scan ONE code, plug in ONE box. No Tailscale, no accounts, no settings beyond their camera addresses.*

## The family experience (the acceptance test for every decision below)

**Mother/Aunt do exactly this:**
1. Install the app (link Jon sends; one-time "allow unknown apps" tap).
2. Open the app → it asks to scan the card Jon gave them → camera opens → scan → "You're connected."
3. Plug the little box Jon gave them into their router (network cable + power cable). A green light means it's working.
4. In the app, type each camera's address and camera login (the setup card Jon gives them has these steps per camera brand, with pictures).
5. Tap **Start listening**. It works at home. It works at the grocery store. They never think about networks again.

If any design choice adds a step, a setting, an account, or a decision for them, it fails this spec.

## Architecture

Three pieces, all owned by Jon (no vendor cloud, no subscriptions, no new monthly cost):

```
Their phone (app + tunnel inside)  ──outbound──▶  Jon's hub  ◀──outbound──  Their house box (ESP32)
                                                        │                        │ forwards
                                                        └──── routed ───┐        ▼
                                                                        └──▶ their cameras (RTSP)
```

- **Hub** — a WireGuard server on Nexus at Jon's house. Both the phone and the house box dial OUT to it, so nobody's home router needs holes punched in it — except Jon's own: one UDP port forward on Jon's eero to Nexus, with a DDNS name so the endpoint survives Jon's ISP changing his home IP. WireGuard only answers authenticated peers; a forwarded WireGuard port is the standard, safe way to run it.
  - *Fallback if Jon's home connection proves unreliable: the same hub config moves to a ~$5/mo VPS unchanged. That is a money decision for Jon, not assumed here.*
- **House box** — ESP32 with wired Ethernet (WT32-ETH01 class). Pre-flashed by Jon with that house's keys. Learns the house subnet from its own DHCP lease (no per-house network config). Runs WireGuard to the hub and NAT-forwards tunnel traffic to the LAN, so the phone can reach camera addresses exactly as if it were home. Status LED (green = tunnel up), hardware watchdog, auto-reconnect/auto-reboot on hang. Jon keeps a pre-flashed spare per house.
- **App** — gains a "family mode": the WireGuard tunnel library folded into the app. Scanning Jon's QR card loads the full config (hub endpoint, keys, tunnel address). When listening is on and a camera isn't reachable directly, the app brings the tunnel up itself and retries. No VPN app, no toggles, no visible machinery. At home it connects directly over Wi-Fi as today.

## Provisioning (Jon's side — the only place complexity is allowed to live)

One script on the hub: `add-house <name>` produces:
1. The ESP32 config for that house (Jon flashes it before handing/mailing the box).
2. A printable QR card for the phone (full WireGuard config in the QR, like the official WireGuard app's import — Jon hands it over in person or by mail; treat the card like a house key).
3. A one-page camera setup card for that house's camera brands (from the family setup card content).

Revoking a house = delete its peers on the hub. One command.

## House variant: Wyze houses (Mom — the pilot, decided 2026-12-05)

Mom's cameras are Wyze, and stock Wyze firmware has **no RTSP at all** (official RTSP firmware existed only for Cam v2 / Pan v1, is deprecated, and is not the plan). So Mom's house box is a **Raspberry Pi**, not an ESP32, running:

- **docker-wyze-bridge** — signs into Mom's Wyze account and restreams every camera as local RTSP (`rtsp://<box>:8554/<camera-name>`, audio included). Needs her Wyze email/password + an API ID/Key from the Wyze Developer Portal — created once by Jon during provisioning, stored only on her box.
- The same WireGuard tunnel + LAN forwarding as the ESP32 design (commodity Linux: wg + forwarding).

The app doesn't know the difference — it just gets RTSP addresses, which Jon pre-prints on her camera card with her cameras' names. Family experience unchanged: plug in the box, scan the code, done. Bonus of the Pi here: the bridge is unofficial and Wyze has broken it before (2024 API-key change) — on a Pi, Jon can SSH in through the tunnel and fix/update it remotely. The ESP32 design remains the plan for RTSP-native houses (Tapo/Reolink/etc.).

## Build order (spike first — prove the risky piece before building on it)

- **Phase 0 — ESP32 spike (the whole design stands or falls here).** On a bench ESP32: WireGuard tunnel up to a test hub + NAT forwarding of a REAL camera RTSP audio stream through the tunnel, sustained 1 hour. Verify the current state of ESP32 WireGuard libraries first (maintained port, ESP-IDF version); if the wired-Ethernet path fights, prove it on Wi-Fi STA, then port to the WT32-ETH01. **Do not proceed past Phase 0 on hope — if ESP32 forwarding proves unreliable, the house box falls back to a Raspberry Pi with the same provisioning design, and the family experience does not change.**
- **Phase 1 — Hub.** WireGuard on Nexus, peer management script, DDNS + Jon's one eero port forward (Jon's tap — eero is app-only). Verify: a phone on cellular reaches a test peer through the hub.
- **Phase 2 — App family mode.** Tunnel integration, QR scan-to-join, auto-tunnel on unreachable camera, plain-language states ("Connected", "Connecting…", "Can't reach your cameras — check the little box's light is green"). Existing direct-LAN behavior unchanged for Jon's own use.
- **Phase 3 — Provisioning + cards.** `add-house` script, QR card template, per-brand camera cards. Pilot install at the first house; Jon reviews the family's actual experience before house #2.

## Simplicity rules for the app work

- Family mode hides: Frigate finder, gain sliders stay (harmless), dashboard password, API — anything not needed to listen and look at birds gets tucked behind an "Advanced" fold or hidden when family mode is on.
- Error messages name the physical thing to check ("the little box by your router") — never IPs, ports, or the word "tunnel" in family-facing text. Jon-facing text can be technical.
- The built-in source names stay Back deck / Front porch (generic enough) and remain renameable by Jon during setup help.

## Open items owned by Jon

- Pilot house: mother or aunt first? And their camera brands (Ring/Blink/Nest would be a dead end — know before building their kit).
- The eero port-forward tap (Phase 1).
- WT32-ETH01 boards: ~$12 each; none confirmed on hand — order needs Jon's OK (money gate).
- Threat-model note accepted by design: the QR card is a house key. Family threat model, in-person handoff — fine. Never put a QR/config in the public repo.
