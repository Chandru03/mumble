# Security

Please report security problems privately through [GitHub's advisory form](https://github.com/Chandru03/mumble/security/advisories/new) or by email to hello@saltlab.app, not in a public issue. Include what you found, how to reproduce it, and the commit you used. Fixes go into `main`.

What matters most here:

- dictated text or audio leaving the phone while cloud rewrites are off
- the Gemini API key being readable outside the app (it's encrypted with a key held in Android Keystore)
- the auto-paste accessibility service reading or typing more than the finished dictation
