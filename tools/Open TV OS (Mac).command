#!/bin/bash
# TV OS on this Mac, in a window of its own. Control+Command+F leaves full screen, Command+Q closes it.
cd "$(dirname "$0")" || exit 1
url="file://$(pwd | sed 's/ /%20/g')/../web/index.html"
for app in "Google Chrome" "Microsoft Edge" "Brave Browser"; do
  if [ -d "/Applications/$app.app" ]; then open -na "$app" --args "--app=$url" --start-fullscreen; exit 0; fi
done
open ../web/index.html
