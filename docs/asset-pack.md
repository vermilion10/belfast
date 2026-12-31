# Asset pack

The admin panel downloads icons, ship thumbnails and other art from the official CDN. Since EN 9.4.82 the game ships its base art inside the client's OBB file and the CDN no longer hosts those bundles, so they need a local asset pack. Art added in later updates still comes from the CDN.

Build a pack with the `assetpack` tool, from a device that has the game installed (over adb) or from a copy of its OBB file:

```
go run ./cmd/assetpack -adb <device serial> -o assetpack.zip
go run ./cmd/assetpack -obb main.<version>.com.YoStarEN.AzurLane.obb -o assetpack.zip
```

Install it by extracting the zip into `assets/pack` next to the database (`.cache/assets/pack` by default), or write it there directly with `-dir .cache/assets/pack`. In the Android app, use **Import assets** and either pick the zip or enter a direct link to it. Rebuild the pack when a game update ships a new OBB.

A link can point to any host that serves the file over HTTPS or HTTP, such as an R2 or S3 bucket, a VPS or a home server. For a protected file, use a presigned link or put the credentials in the link (`https://user:password@host/assetpack.zip`). The app resumes the download when the connection drops, as long as the host supports range requests, and remembers the last link. Use plain HTTP only on a network you trust.

Keep the pack private: it contains the game's own art.
