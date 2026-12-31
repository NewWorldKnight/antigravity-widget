# Antigravity Widget Companion Bridge (Fedora Linux)

A zero-dependency Python 3 HTTP status bridge that exposes `GET /status` for the Antigravity Android Widget.

## Quick Setup (`systemd --user`)

1. Install the script and unit file:
   ```bash
   mkdir -p ~/.local/share/antigravity-bridge ~/.config/systemd/user
   cp bridge_server.py ~/.local/share/antigravity-bridge/bridge_server.py
   chmod +x ~/.local/share/antigravity-bridge/bridge_server.py
   cp antigravity-bridge.service ~/.config/systemd/user/antigravity-bridge.service
   ```

2. Create an environment file with a generated Bearer token and your Tailscale/LAN bind IP:
   ```bash
   cat > ~/.config/antigravity-bridge.env <<EOF
   ANTIGRAVITY_BRIDGE_BIND=127.0.0.1
   ANTIGRAVITY_BRIDGE_PORT=8765
   ANTIGRAVITY_BRIDGE_TOKEN=$(python3 -c 'import secrets; print(secrets.token_urlsafe(32))')
   ANTIGRAVITY_INSTANCE_NAME=$(hostname -s)
   EOF
   chmod 600 ~/.config/antigravity-bridge.env
   ```
   > Tip: Replace `127.0.0.1` with your Tailscale IP (`tailscale ip -4`) so your phone can reach the bridge securely without exposing it to public networks.

3. Enable and start the service:
   ```bash
   systemctl --user daemon-reload
   systemctl --user enable --now antigravity-bridge.service
   systemctl --user status antigravity-bridge.service
   ```

4. Verify locally:
   ```bash
   source ~/.config/antigravity-bridge.env
   curl -H "Authorization: Bearer ${ANTIGRAVITY_BRIDGE_TOKEN}" \
     "http://${ANTIGRAVITY_BRIDGE_BIND}:${ANTIGRAVITY_BRIDGE_PORT}/status"
   ```
