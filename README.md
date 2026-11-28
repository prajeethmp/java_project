# CarePulse — Multithreaded Hospital Management System (Java 17 + H2 JDBC)

A clean Java project demonstrating **multithreading concepts**, **H2 JDBC connection pooling & ACID transactions**, and an **Apple-inspired web dashboard** served directly from Java's built-in HTTP server.

## Architecture

```
com.hospital
├── HospitalApp.java                  # Launches Web UI by default (--demo / --cli supported)
├── model/
│   ├── Priority.java                 # CRITICAL(1), URGENT(2), NORMAL(3)
│   ├── Patient.java                  # Patient record
│   ├── Doctor.java                   # Doctor record
│   ├── Ward.java                     # Ward bed capacity record
│   └── AdmissionOutcome.java         # COMMITTED / WARD_FULL / ALREADY_ADMITTED
├── db/
│   └── DatabaseManager.java          # H2 JdbcConnectionPool (DataSource) + schema/seed
├── dao/
│   └── HospitalDao.java              # Parameterized PreparedStatements + ACID transactions
├── concurrent/
│   ├── ActivityLog.java              # Thread-safe event buffer for live UI trace
│   ├── TriageQueueManager.java       # PriorityBlockingQueue + Fixed Doctor Thread Pool
│   └── WardMonitorTask.java          # ScheduledExecutorService background monitor
└── web/
    ├── JsonUtil.java                 # Zero-dependency JSON serializer/parser
    └── HospitalWebServer.java        # Embedded HttpServer serving web/ + REST API
```

## How to Run

### Launch the Apple-inspired Web Dashboard (default):
```bat
run.bat
```
Opens `http://127.0.0.1:8080` in your browser automatically.

### Run the Console Concurrency Simulation:
```bat
run.bat --demo
```

### Run the Interactive Console Menu:
```bat
run.bat --cli
```
