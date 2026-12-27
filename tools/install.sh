#!/bin/bash
# TV OS: puts TV OS on an Android TV, Google TV or Fire TV over your home network, from a Mac or Linux.
#   ./install.sh [address]            install        ./install.sh --remove [address]    take it off again
# It asks before each thing it sets up on the TV and switches nothing off: the TV's own home screen stays.
# It uses Google's own "adb" program; if there is none, it offers to fetch it from Google (dl.google.com).
cd "$(dirname "$0")" || exit 1
pkg=dev.tvos.launcher; service=$pkg/$pkg.PowerService; remove=; export ANDROID_ADB_SERVER_PORT=5047
[ "$1" = --remove ] && { remove=1; shift; }
address=$1
say() { printf '  %s\n' "$1"; }
ask() { [ -n "$TVOS_YES" ] && return 0; read -r -p "  $1 [y/n] " a; [[ $a == [yY]* ]]; }
end() { printf '\n  %s\n\n' "$1"; "$adb" kill-server >/dev/null 2>&1; exit "${2:-0}"; }
tv() { "$adb" -s "$t" shell "$1" </dev/null 2>&1 | tr -d '\r'; }

adb=$(command -v adb); [ -x platform-tools/adb ] && adb=./platform-tools/adb
[ -z "$adb" ] && [ -x "$HOME/Library/Android/sdk/platform-tools/adb" ] && adb=$HOME/Library/Android/sdk/platform-tools/adb
if [ -z "$adb" ]; then
  say 'This needs a small program from Google called adb, which this computer does not have yet.'
  ask 'Fetch it from Google now (about 10 MB, kept in this folder)?' || { say 'Nothing was changed.'; exit 1; }
  case $(uname) in Darwin) os=darwin;; *) os=linux;; esac
  curl -fL -o platform-tools.zip "https://dl.google.com/android/repository/platform-tools-latest-$os.zip" && unzip -q -o platform-tools.zip && rm platform-tools.zip || { say "That didn't work."; exit 1; }
  adb=./platform-tools/adb
fi

if [ -z "$address" ]; then
  say 'On the TV, once:'
  say '  1. Settings, System, About: press OK seven times on "Android TV OS build" (Fire TV: Settings, My Fire TV, About, on the name).'
  say '  2. Go back one step, open Developer options, and switch on "USB debugging" (Fire TV: "ADB debugging").'
  say '     Some TVs have "Wireless debugging" there instead: then switch that on and open it.'
  say '  3. The address is in Settings, Network, on the network you are connected to. It looks like 192.168.1.50.'
  read -r -p '  The address: ' address
  if ask 'Does the TV show "Pair device with pairing code"?'; then
    say 'Choose it on the TV. It shows a code of six numbers and an address with a second number after a colon.'
    read -r -p '  That address (like 192.168.1.50:37123): ' at; read -r -p '  The code: ' code
    "$adb" pair "$at" "$code"
    read -r -p '  Now the address on the "Wireless debugging" page itself (like 192.168.1.50:41234): ' address
  fi
fi
case $address in *:*) t=$address;; *) t=$address:5555;; esac
"$adb" start-server >/dev/null 2>&1; "$adb" connect "$t" </dev/null >/dev/null 2>&1
say 'Look at the TV now: if it asks, tick "Always allow from this computer" and choose Allow.'
for i in $(seq 1 40); do s=$("$adb" -s "$t" get-state 2>/dev/null </dev/null | tr -d '\r'); [ "$s" = device ] && break; [ $((i % 5)) = 0 ] && "$adb" connect "$t" </dev/null >/dev/null 2>&1; sleep 2; done
[ "$s" = device ] || end 'The TV did not answer. Is it on, on the same network, and is debugging switched on?' 1
sdk=$(tv 'getprop ro.build.version.sdk'); name=$(tv 'getprop ro.product.model'); fire=$(tv 'pm list features' | grep amazon.hardware.fire_tv)
say "Connected: $name, Android $(tv 'getprop ro.build.version.release')${fire:+ (Fire TV)}"

if [ -n "$remove" ]; then
  ask "Take TV OS off $name? Its own home screen takes over again" || end 'Nothing was changed.'
  r=$("$adb" -s "$t" uninstall $pkg </dev/null 2>&1); "$adb" disconnect "$t" >/dev/null 2>&1
  case $r in *Success*) end 'TV OS is off the TV. Press Home on the remote.';; *) end "The TV said: $r" 1;; esac
fi
[ "$sdk" -ge 21 ] 2>/dev/null || end 'TV OS needs Android 5 or newer; this one is older.' 1

apk='TV OS.apk'; [ -f "$apk" ] || apk='../TV OS.apk'
if [ ! -f "$apk" ]; then
  say 'The app itself, TV OS.apk, is not in this folder.'
  if ask 'Fetch it from the TV OS releases page now (about 15 MB)?'; then
    curl -fL -o 'TV OS.apk' 'https://github.com/RishvanthAmsaraj/tvos-launcher/releases/download/v1.1.0/TV%20OS.apk' || end "That didn't work. Download TV OS.apk from github.com/RishvanthAmsaraj/tvos-launcher/releases and put it in this folder, then run this again." 1
    apk='TV OS.apk'
  else
    end 'Download TV OS.apk from the releases page and put it in this folder, then run this again.' 1
  fi
fi
say 'Installing...'
tmp=$(mktemp -d); cp "$apk" "$tmp/tvos.apk"; cp speed-guide.dm "$tmp/tvos.dm"
# (with its speed guide, where Android takes one: then it is compiled at once instead of some nights later)
r=; [ "$sdk" -ge 28 ] && r=$("$adb" -s "$t" install-multiple -r "$tmp/tvos.apk" "$tmp/tvos.dm" </dev/null 2>&1)
case $r in *Success*) ;; *) r=$("$adb" -s "$t" install -r "$tmp/tvos.apk" </dev/null 2>&1);; esac
rm -r "$tmp"
case $r in *Success*) say 'Installed.';; *) end "The TV would not install it: $r" 1;; esac

if [ -n "$fire" ]; then say 'On a Fire TV, TV OS opens like any other app: Amazon keeps the Home button for its own home screen.'
else
  if ask "Make TV OS the home screen? (The TV's own stays, in TV OS settings and in the TV's settings)"; then
    if [ "$sdk" -ge 29 ]; then tv "cmd role add-role-holder --user 0 android.app.role.HOME $pkg"; elif [ "$sdk" -ge 24 ]; then tv "cmd package set-home-activity $pkg/.MainActivity"; else say 'Press Home on the remote, choose TV OS, then Always.'; fi
  fi
  say 'Some TVs (Google TV above all) keep the Home button for themselves. TV OS can take it over with a helper of its own, listed under'
  say "Accessibility in the TV's settings. The same helper lets holding Back say goodbye and turn the TV off. It cannot read the screen."
  if ask 'Switch that helper on?'; then
    on=$(tv 'settings get secure enabled_accessibility_services'); [ "$on" = null ] && on=
    case $on in *"$service"*) ;; *) tv "settings put secure enabled_accessibility_services '${on:+$on:}$service'";; esac
    tv 'settings put secure accessibility_enabled 1'
  fi
fi
tv "am start -n $pkg/.MainActivity" >/dev/null; "$adb" disconnect "$t" >/dev/null 2>&1
end 'TV OS is on the TV. The welcome there lets you pick a look: the lake or the photo.'
