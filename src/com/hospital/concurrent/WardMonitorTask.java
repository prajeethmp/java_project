package com.hospital.concurrent;

import com.hospital.dao.HospitalDao;
import com.hospital.model.Ward;

import java.sql.SQLException;
import java.util.List;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.function.Supplier;

public class WardMonitorTask implements AutoCloseable {

    private final HospitalDao dao;
    private final Supplier<TriageQueueManager> triageSupplier;
    private final ActivityLog activityLog;
    private final boolean printToConsole;
    private final ScheduledExecutorService scheduler;

    private volatile String lastSummary = "Initializing monitor...";
    private volatile String lastLoggedSummary = "";

    public WardMonitorTask(HospitalDao dao, Supplier<TriageQueueManager> triageSupplier, ActivityLog activityLog, boolean printToConsole) {
        this.dao = dao;
        this.triageSupplier = triageSupplier;
        this.activityLog = activityLog;
        this.printToConsole = printToConsole;
        this.scheduler = Executors.newSingleThreadScheduledExecutor(runnable -> {
            Thread t = new Thread(runnable, "Vitals-Monitor");
            t.setDaemon(true);
            return t;
        });
    }

    public void start(long intervalMs) {
        scheduler.scheduleAtFixedRate(this::captureSnapshot, 150, intervalMs, TimeUnit.MILLISECONDS);
    }

    private void captureSnapshot() {
        try {
            int consulting = dao.countPatientsByStatus("IN_CONSULTATION");
            int treated = dao.countPatientsByStatus("TREATED");
            int admitted = dao.countPatientsByStatus("ADMITTED");
            List<Ward> wards = dao.findAllWards();

            StringBuilder wardSummary = new StringBuilder();
            for (Ward w : wards) {
                if (!wardSummary.isEmpty()) {
                    wardSummary.append(" | ");
                }
                wardSummary.append(w.name())
                        .append("=")
                        .append(w.availableBeds())
                        .append("/")
                        .append(w.totalBeds());
            }

            TriageQueueManager triage = triageSupplier.get();
            int queueSize = triage == null ? 0 : triage.getQueueSize();
            String summary = String.format("Queue=%d | Consulting=%d | Treated=%d | Admitted=%d | Beds[%s]",
                    queueSize, consulting, treated, admitted, wardSummary);
            lastSummary = summary;

            if (!summary.equals(lastLoggedSummary)) {
                lastLoggedSummary = summary;
                if (activityLog != null) {
                    activityLog.record("Vitals-Monitor", "MONITOR", summary);
                }
                if (printToConsole) {
                    synchronized (System.out) {
                        System.out.printf("  [Vitals-Monitor  ] %s%n", summary);
                    }
                }
            }
        } catch (SQLException ex) {
            if (activityLog != null) {
                activityLog.record("Vitals-Monitor", "SYSTEM", "Query failed: " + ex.getMessage());
            }
        }
    }

    public String getLastSummary() {
        return lastSummary;
    }

    @Override
    public void close() {
        scheduler.shutdownNow();
        try {
            scheduler.awaitTermination(2, TimeUnit.SECONDS);
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
        }
    }
}
