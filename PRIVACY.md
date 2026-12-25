# Privacy

Mumble has no account, no analytics, no ads and no server.

| What | Where it goes |
|---|---|
| Your voice | Turned into text on the phone. Audio is never uploaded or saved. |
| Your text, history and vocabulary | A database on the phone. It's left out of cloud backups. A direct transfer to a new phone carries it over. |
| Clipboard | Finished text is copied there unless you turn that off. Other apps on the phone, such as your keyboard, may read it from there. |

## The one exception: cloud rewrites

This is off unless you add your own Gemini API key and turn it on. Then the text of Key points, Formal, Short and Long rewrites and of voice edits, plus any of your vocabulary terms that appear in it, is sent to Google's Gemini API while you're online. Audio and everyday clean-up still stay on the phone. Google's terms apply to what you send. The key is encrypted on the phone, and you can remove it at any time.

## Permissions

| Permission | Why |
|---|---|
| Microphone | Dictation |
| Notifications, foreground service | Shows that a recording is running and keeps it going with the screen off |
| Modify audio settings | Uses a Bluetooth headset's microphone if you choose it |
| Vibrate | Feedback on start, stop and finish |
| Internet, network state | Only for cloud rewrites |
| Accessibility service (optional) | Auto-paste. It looks at the screen only when a dictation is ready, skips password fields, and sends nothing anywhere. |

If your phone offers its own speech pack for a language and you tap to download it, Android fetches that itself. Mumble only ever uses the on-device version.

The live notification shows a timer and a word count, never what you said.
