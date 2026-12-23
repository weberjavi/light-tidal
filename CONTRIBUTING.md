# Contributing to Ebb

Please include your Ebb version from Settings → About, your LightOS version, what you tried, and what happened. For playback issues, include the selected quality and whether you used Wi-Fi or cellular.

Keep pairing codes, sign-in links, tokens, private URLs and account details out of reports and screenshots.

Run the Android unit tests and the local pairing test in the [build instructions](README.md#build-and-test). Use synthetic data for new test cases. Keep TIDAL-specific behavior under `source/tidal` when possible so that shared player changes stay easy to follow.
