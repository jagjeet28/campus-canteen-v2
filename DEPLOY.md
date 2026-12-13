# Deploying (GitHub + Vercel)

Vercel hosts the **frontend** (`web/` folder). The Java server and MySQL need a host that can run a Java/Docker app and a database.
Free plans and limits change often, so check each provider's current pricing page.

## 0. Before pushing to GitHub
- In `src/Db.java` keep the default password as `"root"`. Never commit your real MySQL password. Use environment variables on the host.
- Commit the connector jar in `lib/` (the Docker build needs it).

## 1. Backend (Java + MySQL) on a Docker-capable host such as Render or Railway
1. Create a MySQL database on a hosting provider and note its host, port, database, user and password.
2. Create a new **Web Service** from your GitHub repo using Docker. Set the Dockerfile path to `deploy/Dockerfile`.
3. Set environment variables:
   - `DB_URL`  e.g. `jdbc:mysql://HOST:PORT/DBNAME?useSSL=true&allowPublicKeyRetrieval=true`
   - `DB_USER`, `DB_PASS`
   - `ALLOWED_ORIGIN`  your Vercel URL, e.g. `https://your-app.vercel.app` (use `*` while testing)
4. Deploy. Open `https://YOUR-BACKEND/api/health`. It should show `{"ok":true}`.

## 2. Frontend on Vercel
1. Edit `web/config.js`: `window.API_BASE = "https://YOUR-BACKEND-URL";`  then commit and push.
2. In Vercel choose **Add New > Project**, import the GitHub repo. `vercel.json` already sets the output folder to `web`. No build command is needed.
3. Deploy and open the Vercel URL.

## Notes
- Sessions are kept in server memory; a restart signs everyone out. Free hosts may sleep when idle, so the first request can be slow.
- The payment flow is a demo. A real gateway (for example Razorpay) needs a merchant account.
