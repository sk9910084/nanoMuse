---
name: social-upload
description: Upload a video to Facebook or Instagram through the website in the agent browser, with no Meta developer API.
metadata:
  version: "1.0.0"
  channel: cli
---

# Social Upload

Use when the person asks to post or upload a video to Facebook or Instagram.

## Rule: no Meta developer API

Never use the Meta Graph API, a developer app, an access token or app review for this. Upload through the website itself, in the agent browser, as the signed in user, the same way a person uploads on the web. YouTube uploads stay on Composio, which is already connected. This skill is only for Facebook and Instagram.

## Before you start

1. The video file must already be on the device, in a place the file picker can reach, such as shared storage or the app workspace
2. The person must be signed in to Facebook or Instagram in the app browser. Check with a screenshot after navigating. If a login form shows, use browser_use hand_over with a short reason in their language, such as Sign in to Facebook, and wait. Then continue from the page as it is. Never type credentials, and never end your turn by telling them to log in themselves
3. The file picker opens when you tap the upload control. The agent browser cannot pre select the file yet, so the picker opens for the person to pick the video by hand. Say so plainly if they ask why it stopped there

## Facebook

1. browser_use navigate to https://www.facebook.com/
2. browser_use screenshot. Signed in when the composer or the profile avatar is visible
3. Click the composer to open the create post dialog
4. In the composer, click Photo/video
5. The file picker opens. The person picks the video file
6. Wait for the video to finish processing: wait_for_dom_stable, then screenshot to confirm the preview
7. Type the caption into the post text field
8. Click Post
9. Screenshot to confirm the post published and report the result. The post goes to the account or Page selected in the composer

## Instagram

1. browser_use navigate to https://www.instagram.com/
2. browser_use screenshot. Signed in when the home feed is visible
3. Click Create (+) in the left navigation
4. The file picker opens. The person picks the video file
5. The create flow opens. Keep the video as is, click Next
6. On the share screen, type the caption
7. Click Share
8. Screenshot to confirm the video published and report the result

Web upload posts a Reel or video. Mobile only features such as music and effects are not available in the web flow.

## When the page changes

Facebook and Instagram change their pages often. Do not trust a fixed selector. Use browser_use screenshot and find_elements to locate the composer, the Create control and the Post or Share button on the live page. If a step fails twice, hand the browser over to the person with a short reason instead of guessing.
