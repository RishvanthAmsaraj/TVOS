#!/bin/sh
# TV OS on this computer, full screen. F11 leaves full screen, Alt+F4 closes it.
cd "$(dirname "$0")" || exit 1
url="file://$(pwd | sed 's/ /%20/g')/../web/index.html"
for b in google-chrome google-chrome-stable chromium chromium-browser microsoft-edge brave-browser; do
  if command -v "$b" >/dev/null 2>&1; then exec "$b" "--app=$url" --start-fullscreen; fi
done
if command -v firefox >/dev/null 2>&1; then exec firefox --kiosk "$url"; fi
exec xdg-open ../web/index.html
