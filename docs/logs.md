# Logs

The Android app keeps the server's log across restarts, up to about 10 MB. **Export log** saves it as a text file together with the app version, the game data version and the device model. It works while the server is running or stopped.

Turn on **Detailed log** in the settings before starting the server to record every packet as well, which helps with a problem that is hard to reproduce. Outside the app, set `LOG_LEVEL=debug` for the same output.

The admin panel's **Logs** page shows the latest events, with filters for missing handlers and refused requests. **Download** saves the lines currently shown.

Refused requests are logged with the request that caused them. Requests that carry a password are logged without their contents. Logs still contain commander names, account IDs and IP addresses, so check a log before posting it publicly.
