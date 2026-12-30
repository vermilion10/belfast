# Belfast

A private server reimplementation of [Azur Lane](https://en.wikipedia.org/wiki/Azur_Lane), written in Go. It works with the official mobile clients without jailbreak or root.

![Packet progress](https://cdn.molly.sh/belfast/implem.png)

## Admin panel art and the asset pack

The admin panel downloads icons, ship thumbnails and other art from the official CDN. Since EN 9.4.82 the game ships its base art inside the client's OBB file and the CDN no longer hosts those bundles, so they need a local asset pack. Art added in later updates still comes from the CDN.

Build a pack with the `assetpack` tool, from a device that has the game installed (over adb) or from a copy of its OBB file:

```
go run ./cmd/assetpack -adb <device serial> -o assetpack.zip
go run ./cmd/assetpack -obb main.<version>.com.YoStarEN.AzurLane.obb -o assetpack.zip
```

Install it by extracting the zip into `assets/pack` next to the database (`.cache/assets/pack` by default), or write it there directly with `-dir .cache/assets/pack`. In the Android app, use **Import assets** and pick the zip. Rebuild the pack when a game update ships a new OBB.

Keep the pack private: it contains the game's own art.

## Logs

The Android app keeps the server's log across restarts, up to about 10 MB. **Export log** saves it as a text file together with the app version, the game data version and the device model. It works while the server is running or stopped.

Turn on **Detailed log** in the settings before starting the server to record every packet as well, which helps with a problem that is hard to reproduce. Outside the app, set `LOG_LEVEL=debug` for the same output.

The admin panel's **Logs** page shows the latest events, with filters for missing handlers and refused requests. **Download** saves the lines currently shown.

Refused requests are logged with the request that caused them. Requests that carry a password are logged without their contents. Logs still contain commander names, account IDs and IP addresses, so check a log before posting it publicly.
