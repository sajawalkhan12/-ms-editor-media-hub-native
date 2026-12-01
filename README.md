# MS Editor — Native Android starter

This is a native Kotlin Android app (not a WebView wrapper) using the existing Supabase project configuration found in the website source.

## Verified existing categories
- Home (all media)
- Video Songs (`song`)
- Video Prompt (`video_prompt`)
- Image Prompt (`image_prompt`)


## Safety and current scope
- Uses the existing Supabase URL, publishable key, `media` bucket, and `media_items` table.
- Never add a Supabase service-role/secret key to this app or GitHub.
- The app reads existing media, opens playable media links, supports download requests, and includes email/password sign-up and sign-in screens.
- Admin and appearance screens are intentionally cautious placeholders. Do not enable uploads/deletes or overwrite shared appearance settings until the live RLS/storage policies and the original logo/cover asset have been verified. No database tables are created or altered by this project.
- Shared likes/comments/views and write actions are not yet implemented in this initial package.

## Build
Open the repository in Android Studio, or use the included GitHub Actions workflow to build a debug APK. The project uses Android Gradle Plugin 8.6.1, Kotlin 2.0.20, JDK 17, compile SDK 35.


## Branding assets
- `1000000280.jpg` user-provided logo is included as Android launcher icon resources.
- `1000000281.jpg` user-provided wide banner is included on the native home screen.

## Creator Studio (added for AppGallery Rule 4.1 review)
- AI Video Prompt Builder with subject, action, location, camera, lighting, style and aspect-ratio controls.
- AI Image Prompt Builder with composition and visual-quality guidance.
- 3-scene storyboard builder with a 9-second scene outline.
- Social caption and hashtag helper.
- Copy, edit and save generated drafts locally on the device; saved drafts can be copied or deleted.
- Open Creator Studio from the prominent Home card or Settings → Creator Tools.
- All creator outputs are generated on-device from user inputs; no new database tables, external API keys or Supabase writes are required.

### AppGallery reviewer walkthrough
1. Launch the app and open **Creator Studio** from the Home screen.
2. Enter a subject and main idea, then test each Creation Tool option.
3. Tap **Generate Result**, edit the result, then test Copy Result and Save Draft.
4. Open Drafts to view, copy or delete a saved draft.
5. Return Home to browse the existing Video Songs, Video Prompt and Image Prompt content.

Release target: 1.0.5 (versionCode 6), following the Rule 4.1 feedback on the 1.0.4 submission.
