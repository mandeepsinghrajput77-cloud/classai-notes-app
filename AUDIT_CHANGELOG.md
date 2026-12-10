# ClassAI Live Group — Post-Mortem Audit & Fix Log (Dec 2026)

## What was inside the uploaded ZIP
`ClassAI-APK (7).zip` contained ONLY the compiled `ClassAI.apk` — a native WebView shell that loads
https://mandeepsinghrajput77-cloud.github.io/classai-notes-app/ . The app's real source was pulled
from the public GitHub repo `classai-notes-app` (main branch) and audited.

## Files inspected
ClassAI.apk (AndroidManifest.xml, classes.dex, resources), .github/workflows/build.yml, index.html,
www/index.html, www/index_backup.html, manifest.json, package.json, package-lock.json, .gitignore,
bin.txt, assets/icon.png, vendor/pdf.min.js, vendor/pdf.worker.min.js (+ www/vendor copies)

## Requested fixes
1. Photo preview now lives INSIDE a unified search box above the input, with a red ✕ remove button.
2. Mic: root causes fixed (leaked getUserMedia stream blocked recognizer; WebView has no speech
   backend; no TTS cancel). New chain: native Android bridge → Web Speech (continuous=false,
   interimResults=true, clean onend/onerror) → record + Gemini transcription → keyboard-mic guidance.
3. Teacher tab PIN lock: in-page lock screen, server/DB check, per-class unlock, re-lock on code
   switch, every teacher write action guarded, PINs stored hashed (legacy PINs auto-upgraded).
4. Google Drive link fully optional (`drive_pdf_link: link || null`).

## Other bugs found & fixed
- saveCloud() rewrote EVERY class row on every student question: reset models, wiped expiry dates.
- Save Settings / OpenRouter connect wiped student_activity + doubts_log (attendance report) and
  OAuth also erased the class's Gemini/Groq keys.
- fetchCloud downloaded ALL classes' API keys and teacher PINs to every student device.
- PIN change button saved to the wrong class (currentCode, not the teacher code field) and one
  global PIN in localStorage was copied onto any class saved from that device.
- Typing another class code in the Teacher tab let anyone edit/delete a protected class.
- Mermaid/Chart.js/KaTeX never rendered: placeholders were HTML-escaped into visible text.
- XSS: student questions, chapter titles, AI quiz output, history rows inserted unescaped.
- chatBox.innerHTML += destroyed previously drawn charts on each message.
- Student error messages went to a status box inside the hidden Teacher tab (invisible).
- PDF.js loaded as an ES module (no window.pdfjsLib) → "PDF.js library did not load". Now uses the
  bundled vendor/pdf.min.js 3.11.174 with CDN fallback.
- OpenRouter PKCE used the wrong exchange endpoint (/auth/token) → now /api/v1/auth/keys.
- OpenRouter model dropdown ignored (every :free model forced to openrouter/free); duplicate options.
- Teacher MCQ generator only worked with OpenRouter → now Gemini → Groq → OpenRouter.
- Fallback chain: no timeouts (hung provider blocked chain), Gemini multi-part answers truncated,
  image silently dropped on Groq/OpenRouter, hard-coded image/jpeg MIME.
- qa_cache ignored chapter → same question in another chapter returned the wrong answer.
- "Clear History" deleted every student's quiz scores for the class.
- Report dropdown always empty on new devices (teacher_id never written).
- Student quiz stuck on "taiyaar ho rahe hain" when no chapter selected.
- Listen crashed where speechSynthesis is missing; long answers were cut off on Android.
- Large phone photos sent at full resolution (now downscaled to 1600px).
- manifest.json icon pointed to "https://flaticon.com" and was never linked.
- APK: no native voice/TTS, permission auto-granted to any site, PDFs/Drive links opened inside the
  WebView (can't render), no zipalign, random signing key every build (updates fail to install),
  fixed versionCode.

## Deploy steps
1. Replace repo files with this ZIP's contents and push (GitHub Pages updates automatically).
2. Supabase → SQL Editor → run STEP 1 of `supabase_security.sql` (recommended).
3. For installable APK updates: create a keystore once, add repo secrets `KEYSTORE_BASE64`
   (base64 of the .keystore, alias `classai`) and `KEYSTORE_PASSWORD`.
   The first APK with a new key needs one uninstall of the old app.

## Known limit (architecture)
Students' browsers call Gemini/Groq/OpenRouter directly, so the class API keys must reach student
devices (base64 is not encryption). Full protection needs a Supabase Edge Function proxy.
