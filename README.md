# Ledger Expense Tracker

Ledger is a local expense tracker with a Spring Boot REST API, a React and Vite frontend, and Tailwind CSS. Add, edit, or delete expenses and filter the transaction list and spending summaries by month and category. Amounts are in Indian rupees (INR).

## Run locally

Install JDK 17 or newer, Maven 3.6.3 or newer, Node.js 22 LTS or newer, and Docker with Compose. Run these commands from the repository root in two terminals.

**Backend**

Set `LEDGER_DB_PASSWORD` to a local database password in `backend/.env` before the first start. The Compose file creates a dedicated PostgreSQL 18 container named `ledger-postgres` with a persistent volume. The database is available only on this computer at port 55432.

```powershell
cd backend
docker compose up -d --wait
mvn spring-boot:run
```

**Frontend**

```powershell
cd frontend
npm install
npm run dev
```

Open [Ledger](http://localhost:5173). Vite proxies API requests to Spring Boot on port 8080. Spring Data JPA stores expenses and import reports in PostgreSQL. To use different PostgreSQL connection settings, set `LEDGER_DB_URL`, `LEDGER_DB_USER`, and `LEDGER_DB_PASSWORD` in `backend/.env`.

Run `npm run build` in `frontend` to build the frontend or `mvn package` in `backend` to package the API.

## Import expenses

Use **Upload file** to import a PDF, PNG, JPEG, WebP, XLS, or XLSX file up to 8 MB. Create or open `backend/.env` and paste your Gemini key:

```dotenv
GEMINI_API_KEY=your_key_here
```

Start or restart Spring Boot from the `backend` directory. The Spring AI Gemini settings are in `backend/src/main/resources/application.properties`. Git ignores `backend/.env`.

The backend sends PDFs, images, and the extracted cell contents of Excel files with custom headers to Google Gemini 4 Hydrogen. Excel files with `Description`, `Amount`, `Date`, and `Currency` headers are read locally and work without a key. Use Excel date cells or `YYYY-MM-DD` dates, `INR` for currency, and an optional `Category` column. Workbooks may contain up to 500 rows total and 40 columns.

Ledger saves valid INR transactions immediately. Use **Review** to correct uncertain rows and save them manually. Re-uploading the same file skips the transactions already saved from that file and shows any outstanding review rows. **Add expense** remains available for manual entry.

For receipts and invoices, expand **Source details** to see the original total, tax, and available line items. Exported email messages (`.eml`) can include a receipt in the body or as a PDF or image attachment. The import sends that content to Gemini.

Ledger flags likely duplicates and receipt-versus-statement amount differences for review. Use **Skip** to discard a flagged row or **Review** to edit and save it. Merchant and category corrections are remembered locally for future imports. Excel imports can include an optional `Merchant` column.

## Ask Ledger

Enter a spending question such as “How much did I spend on food delivery last month excluding groceries?”, “Compare spending last month and this month”, or “Why did I go over my Food budget last month?”

Ledger handles common monthly question formats locally and sends other questions to the configured Gemini model to identify the operation and filters. The backend reads and calculates results locally, shows the interpreted date ranges and filters, and lists up to 50 matching transactions per period, with IDs, dates, and amounts. Subcategory filters use literal matches in merchant names and descriptions. Each period can cover up to 366 days. Budget questions cover one category and one calendar month.

## Sign in

Ledger uses a single owner account. Set `LEDGER_USERNAME` and `LEDGER_PASSWORD` in `backend/.env`, then restart Spring Boot. The owner account can access the existing expenses, budgets, and subscriptions. Sessions expire after 30 minutes of inactivity. Use the header menu to sign out.
