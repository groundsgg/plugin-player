# Changelog

## [1.12.0](https://github.com/groundsgg/plugin-player/compare/v1.11.0...v1.12.0) (2026-12-27)


### Features

* **minestom:** align compilation and tests for Minecraft 26.4.1 ([#116](https://github.com/groundsgg/plugin-player/issues/116)) ([37064cb](https://github.com/groundsgg/plugin-player/commit/37064cb677057bc5813335ce9fdf8ac19056d87c))
* **player:** support returning to the hub from settings ([#118](https://github.com/groundsgg/plugin-player/issues/118)) ([01222dd](https://github.com/groundsgg/plugin-player/commit/01222dd30cf0646a206c7ac2c4b7337ed65abe2f))
* **settings:** open menu with the advancements key ([#104](https://github.com/groundsgg/plugin-player/issues/104)) ([1861b6c](https://github.com/groundsgg/plugin-player/commit/1861b6c2cb6ffc2bc5ac58ee50d065bc8709f5a6))
* **settings:** redesign shared settings dialogs ([7e5c26e](https://github.com/groundsgg/plugin-player/commit/7e5c26e338ca00e691ee4f0384c58a7a324079cd))
* **settings:** refine compact navigation and icon family ([#110](https://github.com/groundsgg/plugin-player/issues/110)) ([58b32ce](https://github.com/groundsgg/plugin-player/commit/58b32ce26053a67e1e3c2f736d69f6c9f4e48703))


### Bug Fixes

* **player:** bound asynchronous session and settings work ([e6e0847](https://github.com/groundsgg/plugin-player/commit/e6e084773a4bd35fd0d06fd896d6c52f928dffa2))
* preserve settings text during initial display ([#108](https://github.com/groundsgg/plugin-player/issues/108)) ([861de1a](https://github.com/groundsgg/plugin-player/commit/861de1abb94e57bf5e6f365dcdfe13510f34b7b5))
* **settings:** clarify selected options and center region controls ([#112](https://github.com/groundsgg/plugin-player/issues/112)) ([efd8fef](https://github.com/groundsgg/plugin-player/commit/efd8fef115004299628de0233761e66cc5413ed8))
* **settings:** hand off the shortcut directly to the dialog ([#105](https://github.com/groundsgg/plugin-player/issues/105)) ([3094e7f](https://github.com/groundsgg/plugin-player/commit/3094e7f6f6671d5e547af70a9a35244834d8ee9c))
* show settings dialog before loading preferences ([#107](https://github.com/groundsgg/plugin-player/issues/107)) ([0a89cdf](https://github.com/groundsgg/plugin-player/commit/0a89cdf64cc1636bb4e2b953a1754dd101e35506))


### Performance Improvements

* batch settings menu reads by service ([#106](https://github.com/groundsgg/plugin-player/issues/106)) ([7176c0b](https://github.com/groundsgg/plugin-player/commit/7176c0baad3af1874478e8b771d78b73435d75f4))

## [1.11.0](https://github.com/groundsgg/plugin-player/compare/v1.10.2...v1.11.0) (2026-11-30)

### Features

- render system badges for player settings messages ([#93](https://github.com/groundsgg/plugin-player/issues/93)) ([9b91cd1](https://github.com/groundsgg/plugin-player/commit/9b91cd17963acfd323e8f7ef39b5508e9358c1fa))

### Bug Fixes

- show full language names and personalize player feedback ([#95](https://github.com/groundsgg/plugin-player/issues/95)) ([f101a46](https://github.com/groundsgg/plugin-player/commit/f101a46c9a530e0f9d39d05d9d34055a219cab23))

## [1.10.2](https://github.com/groundsgg/plugin-player/compare/v1.10.1...v1.10.2) (2026-10-31)

### Bug Fixes

- **velocity:** consume the verified runtime transfer admission ([#79](https://github.com/groundsgg/plugin-player/issues/79)) ([57dddc5](https://github.com/groundsgg/plugin-player/commit/57dddc52f5ed95121077a63110d76867f90f8451))

## [1.10.1](https://github.com/groundsgg/plugin-player/compare/v1.10.0...v1.10.1) (2026-10-31)

### Bug Fixes

- **settings:** apply saved language immediately across backends ([#77](https://github.com/groundsgg/plugin-player/issues/77)) ([5ccfb5b](https://github.com/groundsgg/plugin-player/commit/5ccfb5b62b0592a355be7c88dbca4eba54133d5c))

## [1.10.0](https://github.com/groundsgg/plugin-player/compare/v1.9.1...v1.10.0) (2026-10-31)

### Features

- **settings:** enable persisted alerts and notification preferences ([#75](https://github.com/groundsgg/plugin-player/issues/75)) ([9cb4d9a](https://github.com/groundsgg/plugin-player/commit/9cb4d9a655f86f845049dd71c48ba3890993b3b4))

## 1.9.1 (2026-10-30)

- Reissue the unchanged scoreboard settings implementation after an incomplete 1.9.0 registry upload.

## [1.9.0](https://github.com/groundsgg/plugin-player/compare/v1.8.0...v1.9.0) (2026-10-30)

### Features

- make the Settings scoreboard switch persistent and functional ([#72](https://github.com/groundsgg/plugin-player/issues/72)) ([94fd019](https://github.com/groundsgg/plugin-player/commit/94fd0196753a28ac1d53039f78543735614d386f))

## [1.8.0](https://github.com/groundsgg/plugin-player/compare/v1.7.1...v1.8.0) (2026-10-30)

### Features

- **settings:** persist and apply the mention sound toggle ([#69](https://github.com/groundsgg/plugin-player/issues/69)) ([c4019be](https://github.com/groundsgg/plugin-player/commit/c4019be8b98a8bda9a7e6c8973842fd60c437535))
- **settings:** play click feedback for menu selections ([#71](https://github.com/groundsgg/plugin-player/issues/71)) ([527f9f6](https://github.com/groundsgg/plugin-player/commit/527f9f69ff8641dec683b99c67072e088a031a8d))

## [1.7.1](https://github.com/groundsgg/plugin-player/compare/v1.7.0...v1.7.1) (2026-10-30)

### Bug Fixes

- **handoff:** refuse a transfer without a handoff cookie cleanly ([#59](https://github.com/groundsgg/plugin-player/issues/59)) ([6e376aa](https://github.com/groundsgg/plugin-player/commit/6e376aa5408878ad9f33afdde6564f7498efcee5))
- **settings:** South America and Africa can be picked ([#68](https://github.com/groundsgg/plugin-player/issues/68)) ([52e1483](https://github.com/groundsgg/plugin-player/commit/52e148340713b4a0a2d351d1c4713000b7406794))

## [1.7.0](https://github.com/groundsgg/plugin-player/compare/v1.6.1...v1.7.0) (2026-10-25)

### Features

- **settings:** Chat & Voice tab with voice settings ([#64](https://github.com/groundsgg/plugin-player/issues/64)) ([78557ca](https://github.com/groundsgg/plugin-player/commit/78557ca0724fa9e6354592ad8c37b6aef6f3ae00))

## [1.6.1](https://github.com/groundsgg/plugin-player/compare/v1.6.0...v1.6.1) (2026-10-25)

### Bug Fixes

- **settings:** hang the module's listeners off the global handler ([#62](https://github.com/groundsgg/plugin-player/issues/62)) ([98907c7](https://github.com/groundsgg/plugin-player/commit/98907c7a4459e451816db0bbc398d79cdcb126c2))

## [1.6.0](https://github.com/groundsgg/plugin-player/compare/v1.5.0...v1.6.0) (2026-10-25)

### Features

- **settings:** /settings on every server ([#60](https://github.com/groundsgg/plugin-player/issues/60)) ([9fd2238](https://github.com/groundsgg/plugin-player/commit/9fd2238eed9480f9cfd1c19c7621ba334ac31a50))

## [1.5.0](https://github.com/groundsgg/plugin-player/compare/v1.4.0...v1.5.0) (2026-10-17)

### Features

- **player:** enforce exact Minecraft profile sessions ([#54](https://github.com/groundsgg/plugin-player/issues/54)) ([4368df8](https://github.com/groundsgg/plugin-player/commit/4368df8385c1ab07f3b8e21b53f13fa619e76757))

### Bug Fixes

- **chat:** align context and message-level colors ([#52](https://github.com/groundsgg/plugin-player/issues/52)) ([5dbda8f](https://github.com/groundsgg/plugin-player/commit/5dbda8f4ce089a0f706a41173d215db728dd3285))

## [1.4.0](https://github.com/groundsgg/plugin-player/compare/v1.3.0...v1.4.0) (2026-10-17)

### Features

- **chat:** unify localized player messages ([#49](https://github.com/groundsgg/plugin-player/issues/49)) ([d624a3a](https://github.com/groundsgg/plugin-player/commit/d624a3a43e3367890a3f5b624f4cbbca5daf8588))

## [1.3.0](https://github.com/groundsgg/plugin-player/compare/v1.2.0...v1.3.0) (2026-10-15)

### Features

- send joining players to their preferred region ([#43](https://github.com/groundsgg/plugin-player/issues/43)) ([08f033b](https://github.com/groundsgg/plugin-player/commit/08f033be163def6ba16e2de95d2af2e6937ec026))

## [1.2.0](https://github.com/groundsgg/plugin-player/compare/v1.1.0...v1.2.0) (2026-10-14)

### Features

- **locale:** refresh a player's language when a backend changed it ([#47](https://github.com/groundsgg/plugin-player/issues/47)) ([d11363d](https://github.com/groundsgg/plugin-player/commit/d11363d3c9a96de65133e3505a77b733a9168bf3))

## [1.1.0](https://github.com/groundsgg/plugin-player/compare/v1.0.0...v1.1.0) (2026-10-14)

### Features

- **edition:** tell backends which players came from Bedrock ([#35](https://github.com/groundsgg/plugin-player/issues/35)) ([1474f6c](https://github.com/groundsgg/plugin-player/commit/1474f6c121cd66ba87013a88edb24c4c9061838a))
- **locale:** make the stored language the player's effective locale ([#46](https://github.com/groundsgg/plugin-player/issues/46)) ([de0f888](https://github.com/groundsgg/plugin-player/commit/de0f8884cf91acecd91279006de94121a02a6af9))

## [1.0.0](https://github.com/groundsgg/plugin-player/compare/v0.6.0...v1.0.0) (2026-08-04)

### ⚠ BREAKING CHANGES

- **presence:** PLAYER_PRESENCE_GRPC_TARGET is replaced by PLAYER_SERVICE_URL. The deploy must set it in the same change that ships this jar; a proxy without it fails at startup rather than at the first login.

### Features

- **presence:** talk to service-player over HTTP ([#33](https://github.com/groundsgg/plugin-player/issues/33)) ([3716964](https://github.com/groundsgg/plugin-player/commit/3716964dc4ca259a8a36ff2a2c0f9b60b3d32aa1))

## [0.6.0](https://github.com/groundsgg/plugin-player/compare/v0.5.0...v0.6.0) (2026-08-02)

### Features

- **presence:** send own proxy id with logout ([#31](https://github.com/groundsgg/plugin-player/issues/31)) ([d1f9896](https://github.com/groundsgg/plugin-player/commit/d1f9896e8dfaf7ea73ef10d9b6fbc1adec2d93c2))

## [0.5.0](https://github.com/groundsgg/plugin-player/compare/v0.4.0...v0.5.0) (2026-07-30)

### Features

- /lang command with per-player, persisted language ([#29](https://github.com/groundsgg/plugin-player/issues/29)) ([7a5df7f](https://github.com/groundsgg/plugin-player/commit/7a5df7f49418d707ef2f4f00ffe60ad4fe59e94e))

## [0.4.0](https://github.com/groundsgg/plugin-player/compare/v0.3.0...v0.4.0) (2026-07-24)

### Features

- **presence:** report the proxy's region, and count players by proxy ([#27](https://github.com/groundsgg/plugin-player/issues/27)) ([7f75835](https://github.com/groundsgg/plugin-player/commit/7f758350e7b1752316ca8ebe2d4a7fea42a4d224))

## [0.3.0](https://github.com/groundsgg/plugin-player/compare/v0.2.0...v0.3.0) (2026-07-21)

### Features

- **presence:** count players by server across the network ([#24](https://github.com/groundsgg/plugin-player/issues/24)) ([1fe0b62](https://github.com/groundsgg/plugin-player/commit/1fe0b62cb69d15c0f7c4905248ee6be08cfe8854))

### Bug Fixes

- **presence:** release the session when a login never arrives ([#25](https://github.com/groundsgg/plugin-player/issues/25)) ([1440647](https://github.com/groundsgg/plugin-player/commit/14406471218567f327e4919c15912ee296b6650f))

## [0.2.0](https://github.com/groundsgg/plugin-player/compare/v0.1.0...v0.2.0) (2026-07-13)

### Features

- add player hearbeats ([#11](https://github.com/groundsgg/plugin-player/issues/11)) ([0bb17d2](https://github.com/groundsgg/plugin-player/commit/0bb17d23c49cbb7a51bf727444b3b1c5b8c7de41))
- **link:** /link and /unlink a Microsoft account from in-game ([#23](https://github.com/groundsgg/plugin-player/issues/23)) ([7afa8cd](https://github.com/groundsgg/plugin-player/commit/7afa8cd157f8ec881026147f5f0ea18c95709189))
- **presence:** publish the network-wide player lookup ([#22](https://github.com/groundsgg/plugin-player/issues/22)) ([0fe9603](https://github.com/groundsgg/plugin-player/commit/0fe960344914df8fc15954844144cf0f7d71d23f))

### Bug Fixes

- update grpc-contracts-player version to 0.2.0 ([#19](https://github.com/groundsgg/plugin-player/issues/19)) ([fd76488](https://github.com/groundsgg/plugin-player/commit/fd76488513d90dcfd295c538556c3c9001483472))

## [0.1.0](https://github.com/groundsgg/plugin-player/compare/v0.0.1...v0.1.0) (2026-01-19)

### Features

- add player login ([#5](https://github.com/groundsgg/plugin-player/issues/5)) ([62c8720](https://github.com/groundsgg/plugin-player/commit/62c872096ef4044bff034bbbadd456cec0ba934f))
- initial commit ([3eabb33](https://github.com/groundsgg/plugin-player/commit/3eabb33de23450f2c560406c7f2abe22643c6d41))
