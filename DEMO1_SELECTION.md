# Demo 1 endpoint selection

Demo 1 remembers the last explicitly selected endpoint across screen changes and
app restarts. A manually entered endpoint is retained as well.

Selection order:

1. The last chosen endpoint, when available on the current demo path.
2. The first endpoint in the displayed list.

Without local additions, the reversed preset list is Gouda, Camembert, Roquefort,
Porsche, Tomato: the three Standard-gateway endpoints are together at the top.
The hotspot's advertised endpoint list is also reversed and remains authoritative
on a direct hotspot. Managed installations do not supply demo endpoints.

A manually entered endpoint can be removed with **Remove … from Demo 1**.
Re-enter it with **Use this endpoint** to restore it.

An automatic fallback does not overwrite the last explicit choice. In particular,
visiting a hotspot which does not advertise the saved endpoint must not forget it.
Selecting an endpoint probes its route and never bypasses gateway verification.
When Demo 1 is open on its own, starting a verified gateway for the first time
in this visit automatically requests a clean demo state using `demo=1`. The
backend clears only DEMO records; genuine infections remain active. Confirmation
still requires gateway and receiver evidence. Refreshing or selecting another
receiver behind that gateway does not reset a subsequent INFECTED demonstration.
A failed startup reset is not repeatedly retried; the visible Set CLEAN control
can retry it. Other expanded demos suppress automatic preparation.

Manual checks:

- With no saved choice or installations, open Demo 1: Gouda is selected and its
  route is probed automatically.
- Register a gateway and a receiver for management. Neither should be added to
  Demo 1 by registration. Add the receiver with **Use this endpoint**.
- Choose another preset, leave Demo 1 and reopen/restart: the choice is restored.
- Enter a custom IPv4 endpoint, restart: it is listed and selected again.
- Enter an unavailable endpoint: retain the selection and show probe failures;
  do not silently choose a reachable endpoint instead.
- Switch between a direct hotspot with a different list and the VPN list: use the
  available fallback and restore the explicit choice when it becomes available.
- A hotspot advertising no endpoints must show no selected endpoint or enabled
  state-changing controls.
- Remove the selected custom endpoint: its draft and saved custom address clear,
  another available endpoint is selected, and old receiver evidence is cleared.
- Re-enter a removed address: it becomes visible and selected again.

Clean-start checks:

- Start with a stale Demo 1 infection, open the screen and wait for verification:
  one demo-only reset is requested and CLEAN must be observed before confirmation.
- Tap Set INFECTED, refresh and select a shared-gateway receiver: remain infected
  until the user requests CLEAN; no repeated automatic reset.
- Without a verified gateway or while another demo is expanded, send no startup
  reset. With a genuine infection present, do not clear it or claim clean.
- Simulate reset failure: show the failure and permit manual retry.

Hotspot route check:

A TaraSec hotspot on Wi-Fi is only the demo gateway when the phone's traffic to
the endpoints really passes through it. A VPN on the phone, mobile data or
another router can carry that traffic past the hotspot: the hotspot would then
mark the phone while the endpoints see another gateway, so Set INFECTED seems
to do nothing. Each poll therefore reads the sender address the selected
endpoint reports, asks that address for its gateway name and compares it with
the hotspot's name (`Demo1Route`).

- Same name: the hotspot is the demo gateway, as before.
- Different name: a red warning names the gateway the traffic really passes and
  the likely cause (VPN active, mobile data). Demo 1 then uses the normal route
  discovery, so Set INFECTED and CLEAN go to that gateway.
- Not readable (for example the endpoint refuses the status request): nothing
  changes, but a red warning appears when Android reports a VPN or mobile data.
  A known bypass is kept until the endpoint can be read again.

The debug report shows the result as `hotspot_route=`.

Manual checks:

- Student hotspot, VPN off: no warning, hotspot mode, Set INFECTED changes the
  endpoints.
- Student hotspot, VPN on: red warning naming the gateway the endpoint sees and
  the VPN; Set INFECTED goes to that gateway.
- Turn the VPN off again: the warning disappears at the next poll and the
  hotspot is the demo gateway again.
