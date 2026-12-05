---
name: godseye
description: Open God's Eye View, the live 3D globe with real planes, ships, satellites and public cameras, in the agent browser.
metadata:
  version: "1.0.0"
  channel: cli
---

# Godseye

Use when the person asks to see God's Eye View, the live globe, planes, ships, satellites or anything on the 3D globe.

## What it is

God's Eye View (bilawalsidhu/gods-eye-view, MIT) is a 3D globe in the browser with real public signals: planes, ships, satellites, earthquakes, fires, weather and public cameras. Click any plane, ship, satellite or camera to track it. Most layers need no key.

## Honest limit, read this first

There is no public hosted globe to open. Checked 2026-12-05, the official site at https://godseyeview.ai is a project page: what it does, the guide, the download page and a waitlist for the hosted version. Do not tell the person the site is the live globe. The live globe runs on a computer.

## Open the site

1. browser_use navigate to https://godseyeview.ai
2. browser_use screenshot to confirm the site loaded
3. Tell the person what is on the page: the project, the guide, the download page and the hosted waitlist
4. If they want the live globe, use the guide below

## Run the live globe on a computer

Needs Node.js 24.14 or later. No account or API keys are needed to start.

1. git clone https://github.com/bilawalsidhu/gods-eye-view
2. cd gods-eye-view
3. npm ci
4. npm run doctor
5. npm run dev
6. Open http://localhost:4173 in a browser

Photorealistic 3D needs a Cesium ion token or a Google Maps key, added through the app POWER UP panel. Flights, ships, satellites, earthquakes, public cameras, radio and launches work without keys.

## On the phone

The globe does not run on the phone yet. The app needs Node.js 24, and no phone runtime is built. Do not claim otherwise. The site opens fine in the agent browser, and the live globe can be shared from a computer to the phone on the local network.

## Looking at a place

Once the live globe is running, fly to a place by typing decimal coordinates, a geo URI such as geo:39.7392,-104.9903, or a bundled city or landmark. Share links carry the camera, layers and one tracked target, so a live target can be handed to the person as a link.
