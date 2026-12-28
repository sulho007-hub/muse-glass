# Muse Glass

An Android app that connects Meta AI glasses to a phone so you can call an AI assistant by voice.
It extends the Meta Wearables Device Access Toolkit sample.

## Key Features
- Glasses camera video streaming and photo capture
- Voice conversation and task intake
- Phone screen sharing (WebRTC)
- Automatic reconnection when the connection drops

## Setup
No secrets are included in this repository.
Copy `Secrets.kt.example` to `Secrets.kt` and enter your own values.
`Secrets.kt`, `local.properties`, and keystores are excluded via `.gitignore`.

## Build
Open the project in Android Studio, set your Meta Wearables SDK access token
in `local.properties`, then build.
Images and binary assets are not included in this public release.

## License
The original sample is subject to Meta Platforms' terms.
