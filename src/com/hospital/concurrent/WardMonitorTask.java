package com.hospital.concurrent;

import com.hospital.dao.HospitalDao;
import com.hospital.model.Ward;

import java.sql.SQLException;
import java.util.List;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;

public class WardMonitorTask implements AutoCloseable {

    private final HospitalDao dao;
    private final TriageQueueManager triage;
    private final ScheduledExecutorService scheduler;

    public WardMonitorTask(HospitalDao dao, TriageQueueManager triage) {
        this.dao = dao;
        this.triage = triage;
        this.scheduler = Executors.newSingleThreadScheduledExecutor(runnable -> {
            Thread t = new Thread(runnable, "Vitals-Monitor");
            t.setDaemon(true);
            return t;
        });
    }

    public void start(long intervalMs) {
        scheduler.scheduleAtFixedRate(this::printSnapshot, 100, intervalMs, TimeUnit.MILLISECONDS);
    }

    private void printSnapshot() {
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

            synchronized (System.out) {
                System.out.printf("  [Vitals-Monitor  ] Queue=%d | Consulting=%d | Treated=%d | Admitted=%d | Beds[%s]%n",
                        triage.getQueueSize(), consulting, treated, admitted, wardSummary);
            }
        } catch (SQLException ex) {
            System.err.println("  [Vitals-Monitor  ] Query failed: " + ex.getMessage());
        }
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
