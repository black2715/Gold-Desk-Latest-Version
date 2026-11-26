# GoldDesk Windows Desktop Application

This folder contains the native Windows PC desktop version of **GoldDesk**, built with 100% functional, mathematical, schema, and cloud-sync parity with the GoldDesk Android app, adapted cleanly for wide PC monitors, mouse/keyboard workflows, Windows clipboard paste, and native file dialogs.

## Features
- **Desktop PC Ergonomics:** Fixed dark navy sidebar (`#111b30`), crisp desktop data tables, 2-column forms, side-by-side Gold Rate & PNB Renewal Poster previews, and keyboard shortcuts (`Ctrl+1`–`9` tabs, `Escape` close modal).
- **Shared Live Cloud Sync:** Connects to the live Firebase project (`gen-lang-client-0831329296`, named Firestore database `ai-studio-golddeskgoldappr-5bb19d5b-2478-40d2-a90e-149654a15910`) with Google Sign-In, real-time bi-directional `onSnapshot` listeners, offline pending queues, and `Sync All Data Now`.
- **Google Drive Photo Backup (`drive.file`):** Connect Google Drive with OAuth auto-refresh + manual token fallback, auto-sync pending JPEGs, and OneDrive/Dropbox connection tests.
- **Hardened Direct Live Gold Rates:** Fetches 22K and 24K rates directly over HTTPS from PNB (`digigoldloan.pnb.bank.in`) with timeout, retry, last-known-rate fallback, >10% variance confirmation guard, and 4-mode rounding + `1086×1448` PNG poster export.
- **Local Encryption:** Encrypts cached customer, loan, and KYC photo records at rest using Windows DPAPI via Electron `safeStorage` + AES-256-GCM (`vaultCrypto.js`).
- **Complete Gold Loan & Operations Suite:** Dashboard, Customers (portraits & multi-file KYC images/PDFs), Gold Loans (with `PA` / `PF` toggle, Loan A/c No., bank staff zero-fee toggle, appraisal photos, delete cascade impact), Inspections, Settlements (5-level cascading filters, Log/Correct/Reverse), Renewals & Tamil/English Notice Posters, Analytics & Reports (with `PA` & `PF` breakdown), and Settings (Calendar holidays + JSON v5 Backup Export/Import).

## How to Run on Windows
1. Ensure Node.js (v18+) is installed.
2. Double-click `run-desktop.bat` (or run `npm install && npm start` inside `GoldDesk\Windows\`).

## How to Build the Windows Installer & Standalone EXE
1. Configure code-signing before public distribution by either setting `CSC_LINK` and `CSC_KEY_PASSWORD` environment variables or filling `build.win.signtoolOptions.certificateSubjectName` / `certificateSha1` in `package.json`.
2. Run `build-installer.bat` (or execute `npm run dist:win` inside `GoldDesk\Windows\`).
3. The NSIS installer (`GoldDesk Setup 1.0.0.exe`) and portable `.exe` are created inside `dist/`.
