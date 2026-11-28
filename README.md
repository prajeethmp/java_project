# Multithreaded Hospital Management System (Java 17 + JDBC)

A clean, modular Java project demonstrating **real-world multithreading concepts** paired with **production-style JDBC database integration**.

## Architecture

```
com.hospital
├── HospitalApp.java                  # CLI menu + --demo concurrency runner
├── model/
│   ├── Priority.java                 # CRITICAL(1), URGENT(2), NORMAL(3)
│   ├── Patient.java                  # Patient domain record
│   └── Ward.java                     # Ward bed inventory record
├── db/
│   └── DatabaseManager.java          # H2 JdbcConnectionPool (DataSource) + schema/seed
├── dao/
│   └── HospitalDao.java              # Parameterized PreparedStatements + ACID transactions
└── concurrent/
    ├── TriageQueueManager.java       # PriorityBlockingQueue + Fixed Doctor Thread Pool
    └── WardMonitorTask.java          # ScheduledExecutorService daemon monitor
```

## Concurrency & Database Highlights

1. **Producer–Consumer Priority Triage (`PriorityBlockingQueue` + `ExecutorService`)**
   - Multiple reception threads register patients and push tickets into `PriorityBlockingQueue`.
   - `CRITICAL` patients preempt `URGENT` and `NORMAL` patients, with FIFO tie-breaking via `AtomicLong`.
   - A pool of 3 doctor worker threads pulls tickets concurrently and updates consultation state in the DB.
2. **Thread-Safe Connection Pooling (`JdbcConnectionPool` / `javax.sql.DataSource`)**
   - Worker threads never share a single static `Connection`. Each DB operation borrows a thread-safe pooled connection via `try-with-resources`.
3. **Race-Free Bed Allocation (ACID Transactions + Conditional SQL Update)**
   - `HospitalDao.admitPatientToWard(...)` runs inside `setAutoCommit(false)` with an atomic conditional update:
     `UPDATE wards SET available_beds = available_beds - 1 WHERE name = ? AND available_beds > 0`.
   - Even when 5 threads hit the last 2 ICU beds at the same instant, exactly 2 commit and 3 roll back cleanly (`available_beds` never drops below `0`).
4. **Live Background Monitoring (`ScheduledExecutorService`)**
   - A daemon thread periodically queries live DB status counts and bed occupancy while worker threads are active.

## How to Run

### Run the automated multithreading + database demo:
```bat
run.bat --demo
```

### Run interactive CLI mode:
```bat
run.bat
```
