# StudyPair for Gourav and Sourav

This Spring Boot server serves the dashboard and talks to MongoDB Atlas. Open the served URL. Opening index.html directly cannot connect. Existing offline dashboard data is separate.

## Before starting

1. In Atlas, open Database Access and change the exposed database password. Create or select a password-based user with readWrite on studypair only. The Atlas website login is separate.
2. In Network Access, allow the server's outbound public IP. For local testing allow your own current public IP. Avoid opening access to the whole internet.
3. Generate two different random private app keys in a password manager. Use 32 letters and digits each. Give each person only their own key privately. Never use the Atlas password as an app key.

## Local Windows test

Install JDK 21 and Maven 3.9, extract the zip to a permanent folder, then run in PowerShell from that folder

    .\Start-StudyPair.ps1

The launcher builds first, prompts for credentials without echoing passwords, and sets process environment variables. Enter the cluster hostname from Atlas when prompted. The database name is studypair. Enter the raw password. The launcher performs URL encoding. Visit http://localhost:8080 on the server computer. Sign in with an app key. Open a separate browser window with the other key. Mark one video complete, wait ten seconds, then verify the completion appears in the other window and after a reload. You can undo the completion. Sign out by opening the sync menu or reloading.

## Shared hosting

Deploy the Dockerfile on a Java-compatible container host with HTTPS and stable outbound IP. Allow that IP in Atlas. Configure the following server secrets through the host's secret settings

    MONGODB_URI=mongodb+srv://USERNAME:PASSWORD@cluster0.example.mongodb.net/studypair?authSource=admin&retryWrites=true&w=majority&serverSelectionTimeoutMS=8000
    GOURAV_KEY=first-person-random-key
    SOURAV_KEY=second-person-random-key

Replace placeholders. URL-encode the username and password individually for the hosted URI. Keep secrets out of Git, build arguments, and the browser. Terminate HTTPS at the host and expose only the HTTPS URL to the pair. Use request rate limits on /api/study. The container listens on PORT or 8080. Both people must use the same deployed URL.

## Data

The 46 lessons are embedded in the frontend. The study_entries collection is created on first write. Each document stores one item with _id, value and revision. Progress and notes are writable only by their owner and readable by both. The daily pick and project tasks are shared. The server checks revisions for concurrent edits. The UI polls every 10 seconds. Leave the tab open while unsaved edits retry. Days use India time.

The app keys are bearer credentials. Rotate the appropriate environment variable and restart if a key is lost. No public registration or account recovery is provided.
