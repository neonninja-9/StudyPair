# StudyPair for Gourav and Sourav

This Spring Boot server serves the dashboard and talks to MongoDB Atlas. Open the served URL. Opening index.html directly cannot connect. Existing offline dashboard data is separate.

## Before starting

1. In Atlas, open Database Access and change the exposed database password. Create or select a password-based user with readWrite on studypair only. The Atlas website login is separate.
2. In Network Access, allow the server's outbound public IP. For local testing allow your own current public IP. Avoid opening access to the whole internet.
3. Choose two different initial StudyPair passwords of 12 to 128 characters. Give each person their own password privately. Never reuse an Atlas or other account password.

## Local Windows test

Install JDK 21 and Maven 3.9, extract the zip to a permanent folder, then run in PowerShell from that folder

    .\Start-StudyPair.ps1

The launcher builds first, prompts for credentials without echoing passwords, and sets process environment variables. Enter the cluster hostname from Atlas when prompted. The database name is studypair. Enter the raw password. The launcher performs URL encoding. Visit http://localhost:8080 on the server computer. Choose your profile and enter your password. Use a different browser or private window for the second profile. Mark one video complete, wait ten seconds, then verify the completion appears in the other window and after a reload. You can undo the completion. Sign out by opening Account and selecting Sign out.

## Shared hosting

Deploy the Dockerfile on a Java-compatible container host with HTTPS and stable outbound IP. Allow that IP in Atlas. Configure the following server secrets through the host's secret settings

    MONGODB_URI=mongodb+srv://USERNAME:PASSWORD@cluster0.example.mongodb.net/studypair?authSource=admin&retryWrites=true&w=majority&serverSelectionTimeoutMS=8000
    GOURAV_PASSWORD=<first password for Gourav>
    SOURAV_PASSWORD=<first password for Sourav>

Replace placeholders. URL-encode the username and password individually for the hosted URI. Keep secrets out of Git, build arguments, and the browser. Terminate HTTPS at the host and expose only the HTTPS URL to the pair. Use request rate limits on /api/study. The container listens on PORT or 8080. Both people must use the same deployed URL.

## Data

The 46 lessons are embedded in the frontend. The study_entries collection is created on first write. Each document stores one item with _id, value and revision. Progress and notes are writable only by their owner and readable by both. The daily pick and project tasks are shared. The server checks revisions for concurrent edits. The UI polls every 10 seconds. Leave the tab open while unsaved edits retry. Days use India time.

## Passwords and sessions

Each first successful login creates a study_users record with a salted PBKDF2-HMAC-SHA256 hash (600,000 iterations). The first passwords are only used to set up missing profiles. During migration an existing GOURAV_KEY or SOURAV_KEY is accepted for that profile's first login if its password variable is absent. Once a profile exists, changes to its environment settings have no effect.

After each person signs in, choose Account and Change password to set a private passphrase. A password change invalidates every session for that profile. Remove both initial passwords and the legacy keys from the hosting environment after both accounts have been created and tested. Keep MONGODB_URI configured.

The browser receives an HttpOnly cookie. Default sessions expire after 12 hours or when the browser discards its session cookie. Remember me lasts 30 days. Only session digests are stored in study_sessions, with a MongoDB TTL index. Use HTTPS in production. The local PowerShell launcher disables Secure cookies for loopback HTTP only.

For a forgotten password, the database administrator can set a new temporary password in the host environment, remove any old key for that user, redeploy, then delete only that user's document in study_users (numeric _id 0 for Gourav or 1 for Sourav). Sign in with the temporary password and change it immediately. This leaves study_entries intact.
