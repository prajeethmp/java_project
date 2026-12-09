package com.hospital.concurrent;

import com.hospital.dao.HospitalDao;
import com.hospital.model.Doctor;
import com.hospital.model.Priority;

import java.sql.SQLException;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.PriorityBlockingQueue;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;

public class TriageQueueManager implements AutoCloseable {

    private record TriageTicket(
            int patientId,
            String patientName,
            String symptoms,
            Priority priority,
            long sequence,
            CompletableFuture<Void> completion
    ) implements Comparable<TriageTicket> {

        @Override
        public int compareTo(TriageTicket other) {
            int priorityOrder = Integer.compare(this.priority.getRank(), other.priority.getRank());
            return priorityOrder != 0 ? priorityOrder : Long.compare(this.sequence, other.sequence);
        }
    }

    private final HospitalDao dao;
    private final List<Doctor> doctors;
    private final int consultationDelayMs;
    private final PriorityBlockingQueue<TriageTicket> queue = new PriorityBlockingQueue<>();
    private final AtomicLong arrivalSequence = new AtomicLong(0);
    private final AtomicInteger treatedCount = new AtomicInteger(0);

    private ExecutorService doctorPool;
    private volatile boolean running = false;

    public TriageQueueManager(HospitalDao dao, List<Doctor> doctors, int consultationDelayMs) {
        this.dao = dao;
        this.doctors = doctors;
        this.consultationDelayMs = consultationDelayMs;
    }

    public synchronized void startDoctors() {
        if (running) {
            return;
        }
        running = true;
        doctorPool = Executors.newFixedThreadPool(doctors.size(), runnable -> {
            Thread t = new Thread(runnable);
            t.setDaemon(true);
            return t;
        });

        for (int i = 0; i < doctors.size(); i++) {
            final Doctor doctor = doctors.get(i);
            final String label = "Doctor-" + (i + 1);
            doctorPool.submit(() -> runDoctorLoop(label, doctor));
        }
    }

    public CompletableFuture<Void> registerAndEnqueue(String name, String symptoms, Priority priority)
            throws SQLException {
        int patientId = dao.registerPatient(name, symptoms, priority);
        long seq = arrivalSequence.incrementAndGet();
        CompletableFuture<Void> future = new CompletableFuture<>();
        TriageTicket ticket = new TriageTicket(patientId, name, symptoms, priority, seq, future);
        queue.put(ticket);
        log(Thread.currentThread().getName(), String.format("Queued #%d %-16s [%-8s] (seq=%d, queue=%d)",
                patientId, name, priority, seq, queue.size()));
        return future;
    }

    private void runDoctorLoop(String threadLabel, Doctor doctor) {
        Thread.currentThread().setName(threadLabel);
        while (running && !Thread.currentThread().isInterrupted()) {
            try {
                TriageTicket ticket = queue.take();
                treatPatient(threadLabel, doctor, ticket);
            } catch (InterruptedException ex) {
                Thread.currentThread().interrupt();
                break;
            }
        }
    }

    private void treatPatient(String threadLabel, Doctor doctor, TriageTicket ticket) {
        try {
            dao.updatePatientStatus(ticket.patientId(), "IN_CONSULTATION", doctor.name());
            log(threadLabel, String.format("%s treating #%d %-16s [%-8s | %s]",
                    doctor.name(), ticket.patientId(), ticket.patientName(), ticket.priority(), ticket.symptoms()));

            if (consultationDelayMs > 0) {
                Thread.sleep(consultationDelayMs);
            }

            dao.updatePatientStatus(ticket.patientId(), "TREATED", doctor.name());
            int total = treatedCount.incrementAndGet();
            log(threadLabel, String.format("Completed #%d %-16s (totalTreated=%d)",
                    ticket.patientId(), ticket.patientName(), total));
            ticket.completion().complete(null);
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
            ticket.completion().completeExceptionally(ex);
        } catch (SQLException ex) {
            log(threadLabel, "DB error treating #" + ticket.patientId() + ": " + ex.getMessage());
            ticket.completion().completeExceptionally(ex);
        }
    }

    public int getQueueSize() {
        return queue.size();
    }

    public int getTreatedCount() {
        return treatedCount.get();
    }

    private static void log(String source, String message) {
        synchronized (System.out) {
            System.out.printf("  [%-16s] %s%n", source, message);
        }
    }

    @Override
    public synchronized void close() {
        running = false;
        if (doctorPool != null) {
            doctorPool.shutdownNow();
            try {
                doctorPool.awaitTermination(3, TimeUnit.SECONDS);
            } catch (InterruptedException ex) {
                Thread.currentThread().interrupt();
            }
        }
    }
}
