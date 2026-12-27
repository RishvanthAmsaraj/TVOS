# TV OS, the browser edition

The same TV OS as a plain JavaScript page: no build step, no server needed.
Runs on Windows, macOS, Linux and Chromebook in a browser window, and on any
TV with a web browser (served from a computer on the same network).

## Try it

- **Right now, in this browser:**
  [https://rishvanthamsaraj.github.io/tvos-launcher/](https://rishvanthamsaraj.github.io/tvos-launcher/)
- **On this computer:** open `index.html` in a browser (or use one of the
  launchers in `tools/`).
- **On another TV in your home:** run `python3 ../tools/serve.py` (or
  `../tools/serve.ps1` on Windows) and type the address it prints into the
  TV's browser.

## Keys

Arrows to move, Enter opens, hold Enter to move or remove an app, Esc goes
back, hold Esc for the goodbye. A mouse, a touch screen and a remote with
arrow keys work too.

## Change things

- **The apps:** `js/apps.js`, one line each. "Edit apps" in TV OS settings
  picks which of them are on the dock.
- **Your own photo:** TV OS settings, "Use your own photo".
- **The scenery:** `img/` and `js/pictures.js`.

## Build the TV packages

`../tv-packages/pack.py` turns this folder into the LG webOS `.ipk` and the
Samsung Tizen `.wgt` package: `python3 ../tv-packages/pack.py . <output>`.

GPL-3.0. Part of TV OS — see the repository README and CREDITS.
