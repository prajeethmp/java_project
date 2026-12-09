# Multithreaded Hospital Management System (Java 17 + H2 JDBC)

A clean, terminal-based Java project demonstrating **multithreading concepts** paired with **H2 JDBC connection pooling and ACID database transactions**.

## Architecture

```
com.hospital
├── HospitalApp.java                  # Interactive terminal menu + --demo runner
├── model/
│   ├── Priority.java                 # CRITICAL(1), URGENT(2), NORMAL(3)
│   ├── Patient.java                  # Patient record
│   ├── Doctor.java                   # Doctor record
│   ├── Ward.java                     # Ward bed capacity record
│   └── AdmissionOutcome.java         # COMMITTED / WARD_FULL / ALREADY_ADMITTED / PATIENT_NOT_FOUND
├── db/
│   └── DatabaseManager.java          # H2 JdbcConnectionPool (DataSource) + schema/seed
├── dao/
│   └── HospitalDao.java              # Parameterized PreparedStatements + ACID transactions
└── concurrent/
    ├── TriageQueueManager.java       # PriorityBlockingQueue + Fixed Doctor Thread Pool
    └── WardMonitorTask.java          # ScheduledExecutorService background monitor
```

## How to Run (Terminal Only)

### Run the interactive terminal menu:
```bat
run.bat
```

### Run the automated multithreading & database simulation:
```bat
run.bat --demo
```
