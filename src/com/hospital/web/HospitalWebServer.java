package com.hospital.web;

import com.hospital.HospitalApp;
import com.hospital.concurrent.ActivityLog;
import com.hospital.concurrent.TriageQueueManager;
import com.hospital.concurrent.WardMonitorTask;
import com.hospital.dao.HospitalDao;
import com.hospital.db.DatabaseManager;
import com.hospital.model.AdmissionOutcome;
import com.hospital.model.Doctor;
import com.hospital.model.Patient;
import com.hospital.model.Priority;
import com.hospital.model.Ward;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.BindException;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.SQLException;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;

public class HospitalWebServer implements AutoCloseable {

    private final DatabaseManager db;
    private final HospitalDao dao;
    private final ActivityLog activityLog;
    private final TriageQueueManager liveTriage;
    private final AtomicReference<TriageQueueManager> activeTriageRef;
    private final WardMonitorTask monitor;
    private final Path webRoot;
    private final HttpServer server;
    private final ExecutorService httpPool;
    private final AtomicBoolean demoRunning = new AtomicBoolean(false);

    public HospitalWebServer(DatabaseManager db, HospitalDao dao, int preferredPort) throws IOException, SQLException {
        this.db = db;
        this.dao = dao;
        this.activityLog = new ActivityLog();
        List<Doctor> doctors = dao.findAllDoctors();
        this.liveTriage = new TriageQueueManager(dao, doctors, 950, activityLog);
        this.liveTriage.startDoctors();
        this.activeTriageRef = new AtomicReference<>(liveTriage);
        this.monitor = new WardMonitorTask(dao, activeTriageRef::get, activityLog, false);
        this.monitor.start(700);
        this.webRoot = Path.of("web").toAbsolutePath().normalize();
        this.httpPool = Executors.newFixedThreadPool(8);
        this.server = bindServer(preferredPort);
        this.server.setExecutor(httpPool);
        registerRoutes();
    }

    private HttpServer bindServer(int preferredPort) throws IOException {
        try {
            return HttpServer.create(new InetSocketAddress("127.0.0.1", preferredPort), 0);
        } catch (BindException ex) {
            return HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        }
    }

    private void registerRoutes() {
        server.createContext("/api/state", this::handleState);
        server.createContext("/api/patients", this::handlePatients);
        server.createContext("/api/admissions", this::handleAdmissions);
        server.createContext("/api/demo", this::handleDemo);
        server.createContext("/api/reset", this::handleReset);
        server.createContext("/", this::handleStatic);
    }

    public void start() {
        activityLog.record("System", "SYSTEM", "Hospital server ready with 3 Doctor threads and H2 connection pool.");
        server.start();
    }

    public int getPort() {
        return server.getAddress().getPort();
    }

    private void handleState(HttpExchange ex) throws IOException {
        if (!"GET".equalsIgnoreCase(ex.getRequestMethod())) {
            sendJson(ex, 405, "{\"ok\":false,\"message\":\"Method not allowed\"}");
            return;
        }
        try {
            TriageQueueManager triage = activeTriageRef.get();
            List<Patient> patients = dao.findAllPatients();
            List<Ward> wards = dao.findAllWards();
            List<HospitalDao.AdmissionView> admissions = dao.findAdmissionViews();
            List<TriageQueueManager.DoctorThreadState> doctorStates = triage.getDoctorStates();
            List<TriageQueueManager.QueuedTicketView> queued = triage.getQueuedSnapshot();
            List<ActivityLog.ActivityEvent> events = activityLog.getRecent(50);

            int waiting = 0;
            int consulting = 0;
            int treated = 0;
            int admitted = 0;
            for (Patient p : patients) {
                switch (p.status()) {
                    case "WAITING" -> waiting++;
                    case "IN_CONSULTATION" -> consulting++;
                    case "TREATED" -> treated++;
                    case "ADMITTED" -> admitted++;
                    default -> {
                    }
                }
            }

            String doctorsJson = JsonUtil.joinArray(doctorStates.stream().map(d -> String.format(
                    "{\"threadName\":%s,\"doctorName\":%s,\"specialty\":%s,\"busy\":%s,\"currentPatient\":%s,\"currentPriority\":%s,\"patientsHandled\":%d}",
                    JsonUtil.quote(d.threadName()),
                    JsonUtil.quote(d.doctorName()),
                    JsonUtil.quote(d.specialty()),
                    d.busy(),
                    JsonUtil.quote(d.currentPatient()),
                    JsonUtil.quote(d.currentPriority() == null ? null : d.currentPriority().name()),
                    d.patientsHandled()
            )).toList());

            String queuedJson = JsonUtil.joinArray(queued.stream().map(q -> String.format(
                    "{\"patientId\":%d,\"patientName\":%s,\"symptoms\":%s,\"priority\":%s,\"sequence\":%d}",
                    q.patientId(),
                    JsonUtil.quote(q.patientName()),
                    JsonUtil.quote(q.symptoms()),
                    JsonUtil.quote(q.priority().name()),
                    q.sequence()
            )).toList());

            String wardsJson = JsonUtil.joinArray(wards.stream().map(w -> String.format(
                    "{\"name\":%s,\"totalBeds\":%d,\"availableBeds\":%d}",
                    JsonUtil.quote(w.name()), w.totalBeds(), w.availableBeds()
            )).toList());

            String patientsJson = JsonUtil.joinArray(patients.stream().map(p -> String.format(
                    "{\"id\":%d,\"name\":%s,\"symptoms\":%s,\"priority\":%s,\"status\":%s,\"assignedDoctor\":%s}",
                    p.id(),
                    JsonUtil.quote(p.name()),
                    JsonUtil.quote(p.symptoms()),
                    JsonUtil.quote(p.priority().name()),
                    JsonUtil.quote(p.status()),
                    JsonUtil.quote(p.assignedDoctor())
            )).toList());

            String admissionsJson = JsonUtil.joinArray(admissions.stream().map(a -> String.format(
                    "{\"id\":%d,\"patientId\":%d,\"patientName\":%s,\"wardName\":%s,\"admittedByThread\":%s,\"admittedAt\":%s}",
                    a.id(),
                    a.patientId(),
                    JsonUtil.quote(a.patientName()),
                    JsonUtil.quote(a.wardName()),
                    JsonUtil.quote(a.admittedByThread()),
                    JsonUtil.quote(a.admittedAt())
            )).toList());

            String eventsJson = JsonUtil.joinArray(events.stream().map(e -> String.format(
                    "{\"id\":%d,\"time\":%s,\"source\":%s,\"category\":%s,\"message\":%s}",
                    e.id(),
                    JsonUtil.quote(e.time()),
                    JsonUtil.quote(e.source()),
                    JsonUtil.quote(e.category()),
                    JsonUtil.quote(e.message())
            )).toList());

            String payload = String.format(
                    "{\"demoRunning\":%s,\"monitorSummary\":%s,\"queueSize\":%d,\"stats\":{\"waiting\":%d,\"consulting\":%d,\"treated\":%d,\"admitted\":%d,\"totalPatients\":%d},\"doctors\":%s,\"queuedTickets\":%s,\"wards\":%s,\"patients\":%s,\"admissions\":%s,\"activities\":%s}",
                    demoRunning.get(),
                    JsonUtil.quote(monitor.getLastSummary()),
                    triage.getQueueSize(),
                    waiting, consulting, treated, admitted, patients.size(),
                    doctorsJson, queuedJson, wardsJson, patientsJson, admissionsJson, eventsJson
            );
            sendJson(ex, 200, payload);
        } catch (SQLException err) {
            sendJson(ex, 500, "{\"ok\":false,\"message\":" + JsonUtil.quote(err.getMessage()) + "}");
        }
    }

    private void handlePatients(HttpExchange ex) throws IOException {
        if (!"POST".equalsIgnoreCase(ex.getRequestMethod())) {
            sendJson(ex, 405, "{\"ok\":false,\"message\":\"Method not allowed\"}");
            return;
        }
        if (demoRunning.get()) {
            sendJson(ex, 409, "{\"ok\":false,\"message\":\"Simulation is running. Please wait a moment.\"}");
            return;
        }
        Map<String, String> body = JsonUtil.parseFlatObject(readBody(ex));
        String name = trimOrEmpty(body.get("name"));
        String symptoms = trimOrEmpty(body.get("symptoms"));
        Priority priority = Priority.fromInput(body.get("priority"));

        if (name.isEmpty()) {
            sendJson(ex, 400, "{\"ok\":false,\"message\":\"Patient name is required.\"}");
            return;
        }
        if (symptoms.isEmpty()) {
            symptoms = "General consultation";
        }

        try {
            Thread.currentThread().setName("Web-Reception");
            liveTriage.registerAndEnqueue(name, symptoms, priority);
            sendJson(ex, 201, "{\"ok\":true,\"message\":" + JsonUtil.quote("Queued " + name + " (" + priority + ") for triage") + "}");
        } catch (SQLException err) {
            sendJson(ex, 500, "{\"ok\":false,\"message\":" + JsonUtil.quote(err.getMessage()) + "}");
        }
    }

    private void handleAdmissions(HttpExchange ex) throws IOException {
        if (!"POST".equalsIgnoreCase(ex.getRequestMethod())) {
            sendJson(ex, 405, "{\"ok\":false,\"message\":\"Method not allowed\"}");
            return;
        }
        Map<String, String> body = JsonUtil.parseFlatObject(readBody(ex));
        int patientId;
        try {
            patientId = Integer.parseInt(trimOrEmpty(body.get("patientId")));
        } catch (NumberFormatException err) {
            sendJson(ex, 400, "{\"ok\":false,\"message\":\"Valid patientId is required.\"}");
            return;
        }
        String wardName = trimOrEmpty(body.get("wardName")).toUpperCase();
        if (wardName.isEmpty()) {
            sendJson(ex, 400, "{\"ok\":false,\"message\":\"Target ward is required.\"}");
            return;
        }

        String threadName = "Admit-Web-" + (Thread.currentThread().getId() % 100);
        try {
            AdmissionOutcome outcome = dao.admitPatientToWard(patientId, wardName, threadName);
            switch (outcome) {
                case COMMITTED -> {
                    String msg = "COMMITTED bed in " + wardName + " for patient #" + patientId;
                    activityLog.record(threadName, "ADMISSION", msg);
                    sendJson(ex, 200, "{\"ok\":true,\"outcome\":\"COMMITTED\",\"message\":" + JsonUtil.quote("Transaction " + msg) + "}");
                }
                case WARD_FULL -> {
                    String msg = "ROLLED BACK admission for #" + patientId + " (" + wardName + " full or unavailable)";
                    activityLog.record(threadName, "ADMISSION", msg);
                    sendJson(ex, 409, "{\"ok\":false,\"outcome\":\"WARD_FULL\",\"message\":" + JsonUtil.quote("Transaction " + msg) + "}");
                }
                case ALREADY_ADMITTED -> {
                    String msg = "ROLLED BACK admission for #" + patientId + " (patient already admitted)";
                    activityLog.record(threadName, "ADMISSION", msg);
                    sendJson(ex, 409, "{\"ok\":false,\"outcome\":\"ALREADY_ADMITTED\",\"message\":" + JsonUtil.quote("Transaction " + msg) + "}");
                }
                case PATIENT_NOT_FOUND ->
                        sendJson(ex, 404, "{\"ok\":false,\"outcome\":\"PATIENT_NOT_FOUND\",\"message\":\"Patient not found.\"}");
            }
        } catch (SQLException err) {
            sendJson(ex, 500, "{\"ok\":false,\"message\":" + JsonUtil.quote(err.getMessage()) + "}");
        }
    }

    private void handleDemo(HttpExchange ex) throws IOException {
        if (!"POST".equalsIgnoreCase(ex.getRequestMethod())) {
            sendJson(ex, 405, "{\"ok\":false,\"message\":\"Method not allowed\"}");
            return;
        }
        if (!demoRunning.compareAndSet(false, true)) {
            sendJson(ex, 409, "{\"ok\":false,\"message\":\"Concurrency demo is already running.\"}");
            return;
        }

        Thread demoThread = new Thread(() -> {
            try {
                db.resetDemoData();
                activityLog.clear();
                activityLog.record("Demo-Runner", "SYSTEM", "Started 3-phase multithreading & JDBC race simulation.");
                HospitalApp.runConcurrencyDemo(dao, activityLog, activeTriageRef::set, 850, false);
                activityLog.record("Demo-Runner", "SYSTEM", "Simulation finished. All threads synced and DB verified.");
            } catch (Exception err) {
                activityLog.record("Demo-Runner", "SYSTEM", "Simulation failed: " + err.getMessage());
            } finally {
                activeTriageRef.set(liveTriage);
                demoRunning.set(false);
            }
        }, "Demo-Coordinator");
        demoThread.setDaemon(true);
        demoThread.start();

        sendJson(ex, 202, "{\"ok\":true,\"started\":true,\"message\":\"Multithreading simulation started\"}");
    }

    private void handleReset(HttpExchange ex) throws IOException {
        if (!"POST".equalsIgnoreCase(ex.getRequestMethod())) {
            sendJson(ex, 405, "{\"ok\":false,\"message\":\"Method not allowed\"}");
            return;
        }
        if (demoRunning.get()) {
            sendJson(ex, 409, "{\"ok\":false,\"message\":\"Cannot reset while simulation is running.\"}");
            return;
        }
        try {
            db.resetDemoData();
            activityLog.clear();
            activityLog.record("System", "SYSTEM", "Database cleared and ward bed counts restored.");
            sendJson(ex, 200, "{\"ok\":true,\"message\":\"Patients & admissions cleared, ward beds restored.\"}");
        } catch (SQLException err) {
            sendJson(ex, 500, "{\"ok\":false,\"message\":" + JsonUtil.quote(err.getMessage()) + "}");
        }
    }

    private void handleStatic(HttpExchange ex) throws IOException {
        if (!"GET".equalsIgnoreCase(ex.getRequestMethod())) {
            ex.sendResponseHeaders(405, -1);
            ex.close();
            return;
        }
        String rawPath = ex.getRequestURI().getPath();
        String relPath = "/".equals(rawPath) ? "index.html" : rawPath.replaceFirst("^/+", "");
        Path resolved = webRoot.resolve(relPath).normalize();
        if (!resolved.startsWith(webRoot) || !Files.isRegularFile(resolved)) {
            byte[] notFound = "Not Found".getBytes(StandardCharsets.UTF_8);
            ex.getResponseHeaders().set("Content-Type", "text/plain; charset=utf-8");
            ex.sendResponseHeaders(404, notFound.length);
            try (OutputStream os = ex.getResponseBody()) {
                os.write(notFound);
            }
            return;
        }

        byte[] content = Files.readAllBytes(resolved);
        ex.getResponseHeaders().set("Content-Type", detectContentType(resolved.getFileName().toString()));
        ex.getResponseHeaders().set("Cache-Control", "no-store");
        ex.sendResponseHeaders(200, content.length);
        try (OutputStream os = ex.getResponseBody()) {
            os.write(content);
        }
    }

    private String detectContentType(String fileName) {
        if (fileName.endsWith(".html")) {
            return "text/html; charset=utf-8";
        }
        if (fileName.endsWith(".css")) {
            return "text/css; charset=utf-8";
        }
        if (fileName.endsWith(".js")) {
            return "application/javascript; charset=utf-8";
        }
        if (fileName.endsWith(".svg")) {
            return "image/svg+xml";
        }
        return "application/octet-stream";
    }

    private String readBody(HttpExchange ex) throws IOException {
        try (InputStream is = ex.getRequestBody()) {
            return new String(is.readAllBytes(), StandardCharsets.UTF_8);
        }
    }

    private void sendJson(HttpExchange ex, int status, String json) throws IOException {
        byte[] bytes = json.getBytes(StandardCharsets.UTF_8);
        ex.getResponseHeaders().set("Content-Type", "application/json; charset=utf-8");
        ex.getResponseHeaders().set("Cache-Control", "no-store");
        ex.sendResponseHeaders(status, bytes.length);
        try (OutputStream os = ex.getResponseBody()) {
            os.write(bytes);
        }
    }

    private static String trimOrEmpty(String s) {
        return s == null ? "" : s.trim();
    }

    @Override
    public void close() {
        server.stop(0);
        httpPool.shutdownNow();
        monitor.close();
        liveTriage.close();
    }
}
