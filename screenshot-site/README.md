# Website Screenshot

A small web app: open it, enter a website, and it takes a screenshot of that site and saves it.

## Online version

The `web/` folder is a version that needs no server, published to GitHub Pages at
https://padawinz-png.github.io/bs2/ by `.github/workflows/pages.yml` on every change to `main`.
It uses the free [Microlink](https://microlink.io) screenshot service (about 50 screenshots a day),
saves screenshots in your browser and downloads them to your device.
Opening `https://padawinz-png.github.io/bs2/?url=example.com` takes the screenshot right away.

## Run the full version yourself

The server version below uses its own headless Chromium, has no daily limit and saves files on the server.

```bash
cd screenshot-site
npm install
npx playwright install chromium   # first time only, downloads the browser
npm start
```

Then open http://localhost:3000.

## Use it

- **Form:** type an address (e.g. `example.com`), pick a device size, optional extra wait and whole-page capture, and press **Take screenshot**. The image is saved on the server and, if *Also download to this device* is ticked, downloaded to your browser too.
- **Open a link and it happens:** `http://localhost:3000/?url=example.com` takes the screenshot as soon as the page is visited. Options: `&device=phone|tablet|laptop|desktop`, `&full=1`, `&delay=3000`, `&download=0`.
- **Direct image link:** `http://localhost:3000/shot?url=example.com` takes and saves the screenshot, then shows the PNG (add `&download=1` to download it). Same options as above, with `full` and `delay`.
- **Default website:** open *Default website*, type a site and press **Save as default**. From then on, opening the page takes a screenshot of it straight away with your saved options, no buttons needed (a `?url=` link still wins). This is saved per browser. To set one for every visitor, put it in `web/config.js` (online version) or start the server with `DEFAULT_URL=example.com`.
- **Saved screenshots** are listed below the form with Download, Retake and Delete.

Files go to `screenshot-site/screenshots/` as `<site>_<date>_<time>_<id>.png`, with a `.json` file beside each (address, page title, time).

## Settings (environment variables)

| Variable | Default | What it does |
|---|---|---|
| `PORT` | `3000` | Port to listen on |
| `HOST` | `127.0.0.1` | Use `0.0.0.0` to reach it from other devices on your network |
| `SHOTS_DIR` | `./screenshots` | Where screenshots are saved |
| `ALLOW_PRIVATE` | off | `1` allows local and private network addresses (blocked by default so the server can't be used to look at your router or other machines) |
| `NAV_TIMEOUT_MS` | `30000` | How long to wait for a page; a slow page is captured as far as it got |
| `IGNORE_HTTPS_ERRORS` | off | `1` accepts sites with bad certificates |
| `CHROMIUM_PATH` | | Use a specific Chrome/Chromium binary |

`npm test` checks the whole flow against a local test page (no internet needed).
