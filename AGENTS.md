# MayesoGo
Offline-first, location-verified exam system for Malawian institutions.
Android app (Kotlin, Jetpack Compose, Room, WorkManager) plus a Django REST backend (PostgreSQL).

## Rules
- Read README.md, docs/database-design.md and docs/implementation-plan.md before changing code.
- Correct answers (options.is_correct) must NEVER be sent to the app or appear in any API response.
- Server business logic goes in backend/<app>/services/, not in views.
- Never hardcode secrets. Use environment variables (.env, listed in .gitignore).
- Do not upgrade Gradle, Kotlin, AGP or library versions unless a build error requires it. Ask first.
- Android package: com.mayesogo.app. minSdk 26.
- Time zone: Africa/Blantyre. Store UTC.
- Write tests for services (marking, crypto, packaging) and for Room DAOs.
- Make small changes. After each task, list the files changed and how to run the tests.
- Ask before deleting files or running destructive commands.

## Commands
Backend: cd backend && source venv/bin/activate && python manage.py test
Android: ./gradlew assembleDebug  and  ./gradlew testDebugUnitTest
