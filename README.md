# Campus Canteen - Pre-Order and Queue Management (v2)

HTML5 + CSS3 + JavaScript frontend | Core Java (OOP) backend | JDBC | MySQL

## What's new in v2
- Payments (demo): Google Pay, PhonePe, Paytm, BHIM UPI, any UPI ID (with UPI QR), or cash at counter; transaction IDs; automatic refund status on cancel
- **Estimated preparation time:** every dish has a prep time; students see "ready in about N min" before and after ordering, counting down while it is being cooked
- Professional redesign with light and dark mode
- Staff: manage menu (add / edit / delete / sold out, set prep time), sales report with chart, top dishes, payment mix, customer feedback, token search
- Student: reorder, print bill, order search and filters, star rating and feedback, QR code on every active token
- Security: PBKDF2 password hashing with a per-user salt (old accounts upgrade automatically on next login), sessions expire after 8 hours, CORS support, logout endpoint

## Run in VS Code
1. Install JDK 17+ and MySQL (running).
2. Copy `mysql-connector-j-x.x.x.jar` into the `lib/` folder (take it from your old project's `lib`).
3. Open `src/Db.java` and set your MySQL password in the `PASS` line (or set the `DB_PASS` environment variable).
4. In the VS Code terminal: `.\run.bat` (Windows) or `./run.sh` (Mac/Linux).
5. Open http://localhost:8080

Tables are created / upgraded automatically, so your old data keeps working.
Accounts: staff `staff@canteen.com` / `staff123`; students register on the sign-in page.

## Structure
```
src/   Main.java (server + REST API) | CanteenService.java (logic) | Db.java (JDBC, schema, hashing) | Json.java | ApiException.java
web/   index.html | style.css | app.js | config.js
deploy/Dockerfile   vercel.json   database/schema.sql
```
See DEPLOY.md for putting it online.
