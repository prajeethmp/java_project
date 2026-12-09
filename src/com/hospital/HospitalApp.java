package com.hospital;

import com.hospital.concurrent.TriageQueueManager;
import com.hospital.concurrent.WardMonitorTask;
import com.hospital.dao.HospitalDao;
import com.hospital.db.DatabaseManager;
import com.hospital.model.AdmissionOutcome;
import com.hospital.model.Doctor;
import com.hospital.model.Patient;
import com.hospital.model.Priority;
import com.hospital.model.Ward;

import java.sql.SQLException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Scanner;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

public class HospitalApp {

    public static void main(String[] args) {
        boolean autoDemo = args.length > 0 && "--demo".equalsIgnoreCase(args[0]);

        try (DatabaseManager db = new DatabaseManager()) {
            db.initializeSchema();
            HospitalDao dao = new HospitalDao(db);

            if (autoDemo) {
                db.resetDemoData();
                runConcurrencyDemo(dao);
                printDatabaseOverview(dao);
                return;
            }

            runInteractiveMenu(db, dao);
        } catch (Exception ex) {
            System.err.println("Application error: " + ex.getMessage());
            ex.printStackTrace();
        }
    }

    private static void runInteractiveMenu(DatabaseManager db, HospitalDao dao) throws Exception {
        List<Doctor> doctors = dao.findAllDoctors();
        try (TriageQueueManager liveTriage = new TriageQueueManager(dao, doctors, 350);
             Scanner scanner = new Scanner(System.in)) {

            liveTriage.startDoctors();
            System.out.println("\n=== Multithreaded Hospital Management System (Terminal + H2 JDBC) ===");
            System.out.println("Active Doctor Worker Threads: " + doctors.stream().map(Doctor::name).toList());

            while (true) {
                System.out.println("""
                        
                        --- MENU ---
                        1. Register & Queue Patient (Live Triage Threads)
                        2. Admit Patient to Ward (ACID DB Transaction)
                        3. View Database Records (Doctors, Patients, Wards, Admissions)
                        4. Run Multithreading & Race-Condition Demo
                        5. Reset Demo Data
                        0. Exit""");
                System.out.print("Choose option: ");
                if (!scanner.hasNextLine()) {
                    return;
                }
                String choice = scanner.nextLine().trim();

                switch (choice) {
                    case "1" -> handleRegisterPatient(scanner, liveTriage);
                    case "2" -> handleAdmitPatient(scanner, dao);
                    case "3" -> printDatabaseOverview(dao);
                    case "4" -> handleDemoMenuOption(scanner, db, dao);
                    case "5" -> {
                        db.resetDemoData();
                        System.out.println("Demo patient/admission records cleared and all ward beds restored.");
                    }
                    case "0" -> {
                        System.out.println("Shutting down doctor thread pool and database connection pool...");
                        return;
                    }
                    default -> System.out.println("Invalid option. Please choose 0-5.");
                }
            }
        }
    }

    private static void handleRegisterPatient(Scanner scanner, TriageQueueManager liveTriage) throws Exception {
        System.out.print("Patient name: ");
        String name = scanner.nextLine().trim();
        if (name.isEmpty()) {
            System.out.println("Name cannot be empty.");
            return;
        }

        System.out.print("Symptoms: ");
        String symptoms = scanner.nextLine().trim();
        if (symptoms.isEmpty()) {
            symptoms = "General checkup";
        }
        System.out.print("Priority (1=CRITICAL, 2=URGENT, 3=NORMAL): ");
        Priority priority = Priority.fromInput(scanner.nextLine());

        CompletableFuture<Void> done = liveTriage.registerAndEnqueue(name, symptoms, priority);
        done.get(5, TimeUnit.SECONDS);
    }

    private static void handleAdmitPatient(Scanner scanner, HospitalDao dao) throws SQLException {
        printPatients(dao);
        System.out.print("Enter Patient ID to admit: ");
        int patientId;
        try {
            patientId = Integer.parseInt(scanner.nextLine().trim());
        } catch (NumberFormatException ex) {
            System.out.println("Invalid Patient ID.");
            return;
        }

        System.out.print("Target Ward (ICU / GENERAL): ");
        String ward = scanner.nextLine().trim().toUpperCase();
        AdmissionOutcome outcome = dao.admitPatientToWard(patientId, ward, Thread.currentThread().getName());
        switch (outcome) {
            case COMMITTED -> System.out.println("Admission COMMITTED for patient #" + patientId + " in ward " + ward + ".");
            case WARD_FULL -> System.out.println("Admission ROLLED BACK: ward '" + ward + "' is full or does not exist.");
            case ALREADY_ADMITTED -> System.out.println("Admission ROLLED BACK: patient #" + patientId + " is already admitted.");
            case PATIENT_NOT_FOUND -> System.out.println("Patient #" + patientId + " not found.");
        }
    }

    private static void handleDemoMenuOption(Scanner scanner, DatabaseManager db, HospitalDao dao) throws Exception {
        List<Ward> wards = dao.findAllWards();
        boolean icuFull = wards.stream().anyMatch(w -> "ICU".equals(w.name()) && w.availableBeds() == 0);
        if (icuFull) {
            System.out.print("ICU currently has 0 beds left. Reset demo data first? (y/n): ");
            if ("y".equalsIgnoreCase(scanner.nextLine().trim())) {
                db.resetDemoData();
            }
        }
        runConcurrencyDemo(dao);
    }

    public static void runConcurrencyDemo(HospitalDao dao) throws Exception {
        System.out.println("\n============================================================");
        System.out.println("  MULTITHREADING & JDBC CONCURRENCY SIMULATION");
        System.out.println("============================================================");

        List<Doctor> doctors = dao.findAllDoctors();
        List<CompletableFuture<Void>> triageFutures = Collections.synchronizedList(new ArrayList<>());

        try (TriageQueueManager simTriage = new TriageQueueManager(dao, doctors, 350);
             WardMonitorTask monitor = new WardMonitorTask(dao, simTriage)) {

            System.out.println("\n[Phase 1] 2 Reception Producer threads registering 8 patients concurrently...");
            ExecutorService producerPool = Executors.newFixedThreadPool(2);
            CountDownLatch producersDone = new CountDownLatch(2);

            Runnable deskA = () -> {
                Thread.currentThread().setName("Reception-A");
                try {
                    triageFutures.add(simTriage.registerAndEnqueue("Rohan Das", "Mild fever", Priority.NORMAL));
                    triageFutures.add(simTriage.registerAndEnqueue("Meera Iyer", "Chest pain", Priority.CRITICAL));
                    triageFutures.add(simTriage.registerAndEnqueue("Kabir Sen", "Sprained ankle", Priority.NORMAL));
                    triageFutures.add(simTriage.registerAndEnqueue("Ananya Roy", "High fever", Priority.URGENT));
                } catch (SQLException ex) {
                    System.err.println("Reception-A error: " + ex.getMessage());
                } finally {
                    producersDone.countDown();
                }
            };

            Runnable deskB = () -> {
                Thread.currentThread().setName("Reception-B");
                try {
                    triageFutures.add(simTriage.registerAndEnqueue("Arjun Verma", "Routine checkup", Priority.NORMAL));
                    triageFutures.add(simTriage.registerAndEnqueue("Sita Patel", "Severe trauma", Priority.CRITICAL));
                    triageFutures.add(simTriage.registerAndEnqueue("Dev Kulkarni", "Asthma attack", Priority.URGENT));
                    triageFutures.add(simTriage.registerAndEnqueue("Neha Kapoor", "Cardiac arrest", Priority.CRITICAL));
                } catch (SQLException ex) {
                    System.err.println("Reception-B error: " + ex.getMessage());
                } finally {
                    producersDone.countDown();
                }
            };

            producerPool.submit(deskA);
            producerPool.submit(deskB);
            producersDone.await(5, TimeUnit.SECONDS);
            producerPool.shutdown();

            System.out.println("\n[Phase 2] 3 Doctor Consumer threads + Scheduled Monitor processing queue by priority...");
            monitor.start(600);
            simTriage.startDoctors();
            CompletableFuture.allOf(triageFutures.toArray(new CompletableFuture[0])).get(10, TimeUnit.SECONDS);

            System.out.println("\n[Phase 3] 5 concurrent Admission threads racing for 2 ICU beds (ACID Transactions)...");
            List<Patient> icuCandidates = dao.findAllPatients().stream()
                    .filter(p -> !"ADMITTED".equals(p.status()))
                    .sorted((a, b) -> Integer.compare(a.priority().getRank(), b.priority().getRank()))
                    .limit(5)
                    .toList();

            ExecutorService admissionPool = Executors.newFixedThreadPool(icuCandidates.size());
            CountDownLatch startGun = new CountDownLatch(1);
            CountDownLatch admissionsDone = new CountDownLatch(icuCandidates.size());
            AtomicInteger succeeded = new AtomicInteger(0);
            AtomicInteger rolledBack = new AtomicInteger(0);

            for (int i = 0; i < icuCandidates.size(); i++) {
                final Patient candidate = icuCandidates.get(i);
                final int threadNum = i + 1;
                admissionPool.submit(() -> {
                    String threadName = "Admit-Thread-" + threadNum;
                    Thread.currentThread().setName(threadName);
                    try {
                        startGun.await();
                        AdmissionOutcome outcome = dao.admitPatientToWard(candidate.id(), "ICU", threadName);
                        if (outcome == AdmissionOutcome.COMMITTED) {
                            succeeded.incrementAndGet();
                            System.out.printf("  [%-16s] COMMITTED ICU bed for #%d %s%n",
                                    threadName, candidate.id(), candidate.name());
                        } else {
                            rolledBack.incrementAndGet();
                            System.out.printf("  [%-16s] ROLLED BACK ICU request for #%d %s (%s)%n",
                                    threadName, candidate.id(), candidate.name(), outcome);
                        }
                    } catch (Exception ex) {
                        System.err.printf("  [%-16s] Error: %s%n", threadName, ex.getMessage());
                    } finally {
                        admissionsDone.countDown();
                    }
                });
            }

            startGun.countDown();
            admissionsDone.await(5, TimeUnit.SECONDS);
            admissionPool.shutdown();

            System.out.printf("%n[Summary] Treated=%d | ICU Admissions Committed=%d | Rolled Back=%d%n",
                    simTriage.getTreatedCount(), succeeded.get(), rolledBack.get());
        }
    }

    private static void printDatabaseOverview(HospitalDao dao) throws SQLException {
        System.out.println("\n=== DATABASE SNAPSHOT (Persisted in H2) ===");
        System.out.println("Doctors:");
        for (Doctor d : dao.findAllDoctors()) {
            System.out.printf("  #%-2d | %-18s | %s%n", d.id(), d.name(), d.specialty());
        }

        System.out.println("\nWards:");
        for (Ward w : dao.findAllWards()) {
            System.out.printf("  %-8s | Total Beds: %d | Available Beds: %d%n",
                    w.name(), w.totalBeds(), w.availableBeds());
        }

        printPatients(dao);

        System.out.println("\nAdmissions:");
        List<String> admissions = dao.findRecentAdmissions();
        if (admissions.isEmpty()) {
            System.out.println("  (none)");
        } else {
            admissions.forEach(row -> System.out.println("  " + row));
        }
    }

    private static void printPatients(HospitalDao dao) throws SQLException {
        System.out.println("\nPatients:");
        List<Patient> patients = dao.findAllPatients();
        if (patients.isEmpty()) {
            System.out.println("  (none)");
            return;
        }
        for (Patient p : patients) {
            System.out.printf("  #%-2d | %-16s | %-8s | %-15s | Doctor: %-18s | %s%n",
                    p.id(), p.name(), p.priority(), p.status(),
                    p.assignedDoctor() == null ? "-" : p.assignedDoctor(),
                    p.symptoms());
        }
    }
}
