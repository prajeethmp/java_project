package com.hospital.concurrent;

import com.hospital.dao.HospitalDao;
import com.hospital.model.Doctor;
import com.hospital.model.Priority;

import java.sql.SQLException;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.PriorityBlockingQueue;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;

public class TriageQueueManager implements AutoCloseable {

    public record QueuedTicketView(
            int patientId,
            String patientName,
            String symptoms,
            Priority priority,
            long sequence
    ) {
    }

    public record DoctorThreadState(
            String threadName,
            String doctorName,
            String specialty,
            boolean busy,
            String currentPatient,
            Priority currentPriority,
            int patientsHandled
    ) {
    }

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
    private final ActivityLog activityLog;

    private final PriorityBlockingQueue<TriageTicket> queue = new PriorityBlockingQueue<>();
    private final AtomicLong arrivalSequence = new AtomicLong(0);
    private final AtomicInteger treatedCount = new AtomicInteger(0);
    private final Map<String, DoctorThreadState> workerStates = new ConcurrentHashMap<>();

    private ExecutorService doctorPool;
    private volatile boolean running = false;

    public TriageQueueManager(HospitalDao dao, List<Doctor> doctors, int consultationDelayMs, ActivityLog activityLog) {
        this.dao = dao;
        this.doctors = doctors;
        this.consultationDelayMs = consultationDelayMs;
        this.activityLog = activityLog;
        for (int i = 0; i < doctors.size(); i++) {
            Doctor doc = doctors.get(i);
            String label = "Doctor-" + (i + 1);
            workerStates.put(label, new DoctorThreadState(label, doc.name(), doc.specialty(), false, null, null, 0));
        }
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

        String source = Thread.currentThread().getName();
        String msg = String.format("Queued #%d %s [%s] (seq=%d, queue=%d)",
                patientId, name, priority, seq, queue.size());
        log(source, "TRIAGE", msg);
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
            DoctorThreadState prev = workerStates.get(threadLabel);
            int handled = prev == null ? 0 : prev.patientsHandled();
            workerStates.put(threadLabel, new DoctorThreadState(
                    threadLabel,
                    doctor.name(),
                    doctor.specialty(),
                    true,
                    "#" + ticket.patientId() + " " + ticket.patientName(),
                    ticket.priority(),
                    handled
            ));

            dao.updatePatientStatus(ticket.patientId(), "IN_CONSULTATION", doctor.name());
            log(threadLabel, "DOCTOR", String.format("%s treating #%d %s [%s | %s]",
                    doctor.name(), ticket.patientId(), ticket.patientName(), ticket.priority(), ticket.symptoms()));

            if (consultationDelayMs > 0) {
                Thread.sleep(consultationDelayMs);
            }

            dao.updatePatientStatus(ticket.patientId(), "TREATED", doctor.name());
            int total = treatedCount.incrementAndGet();
            workerStates.put(threadLabel, new DoctorThreadState(
                    threadLabel,
                    doctor.name(),
                    doctor.specialty(),
                    false,
                    null,
                    null,
                    handled + 1
            ));

            log(threadLabel, "DOCTOR", String.format("%s completed #%d %s (totalTreated=%d)",
                    doctor.name(), ticket.patientId(), ticket.patientName(), total));
            ticket.completion().complete(null);
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
            resetWorkerIdle(threadLabel, doctor);
            ticket.completion().completeExceptionally(ex);
        } catch (SQLException ex) {
            resetWorkerIdle(threadLabel, doctor);
            log(threadLabel, "SYSTEM", "DB error treating #" + ticket.patientId() + ": " + ex.getMessage());
            ticket.completion().completeExceptionally(ex);
        }
    }

    private void resetWorkerIdle(String threadLabel, Doctor doctor) {
        DoctorThreadState prev = workerStates.get(threadLabel);
        int handled = prev == null ? 0 : prev.patientsHandled();
        workerStates.put(threadLabel, new DoctorThreadState(
                threadLabel, doctor.name(), doctor.specialty(), false, null, null, handled));
    }

    public List<QueuedTicketView> getQueuedSnapshot() {
        return queue.stream()
                .sorted()
                .map(t -> new QueuedTicketView(t.patientId(), t.patientName(), t.symptoms(), t.priority(), t.sequence()))
                .toList();
    }

    public List<DoctorThreadState> getDoctorStates() {
        List<DoctorThreadState> list = new ArrayList<>(workerStates.values());
        list.sort(Comparator.comparing(DoctorThreadState::threadName));
        return list;
    }

    public int getQueueSize() {
        return queue.size();
    }

    public int getTreatedCount() {
        return treatedCount.get();
    }

    private void log(String source, String category, String message) {
        if (activityLog != null) {
            activityLog.record(source, category, message);
        }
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
