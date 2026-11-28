package com.hospital.dao;

import com.hospital.db.DatabaseManager;
import com.hospital.model.AdmissionOutcome;
import com.hospital.model.Doctor;
import com.hospital.model.Patient;
import com.hospital.model.Priority;
import com.hospital.model.Ward;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.List;

public class HospitalDao {

    public record AdmissionView(
            int id,
            int patientId,
            String patientName,
            String wardName,
            String admittedByThread,
            String admittedAt
    ) {
    }

    private final DatabaseManager db;

    public HospitalDao(DatabaseManager db) {
        this.db = db;
    }

    public int registerPatient(String name, String symptoms, Priority priority) throws SQLException {
        String sql = "INSERT INTO patients (name, symptoms, priority, status, assigned_doctor) VALUES (?, ?, ?, 'WAITING', NULL)";
        try (Connection conn = db.getConnection();
             PreparedStatement ps = conn.prepareStatement(sql, Statement.RETURN_GENERATED_KEYS)) {
            ps.setString(1, name);
            ps.setString(2, symptoms);
            ps.setString(3, priority.name());
            ps.executeUpdate();

            try (ResultSet keys = ps.getGeneratedKeys()) {
                if (keys.next()) {
                    return keys.getInt(1);
                }
            }
            throw new SQLException("Failed to retrieve generated patient ID.");
        }
    }

    public void updatePatientStatus(int patientId, String status, String assignedDoctor) throws SQLException {
        String sql = "UPDATE patients SET status = ?, assigned_doctor = ? WHERE id = ?";
        try (Connection conn = db.getConnection();
             PreparedStatement ps = conn.prepareStatement(sql)) {
            ps.setString(1, status);
            ps.setString(2, assignedDoctor);
            ps.setInt(3, patientId);
            ps.executeUpdate();
        }
    }

    public AdmissionOutcome admitPatientToWard(int patientId, String wardName, String threadName) throws SQLException {
        String checkPatientSql = "SELECT status FROM patients WHERE id = ?";
        String reserveBedSql = "UPDATE wards SET available_beds = available_beds - 1 WHERE name = ? AND available_beds > 0";
        String insertAdmissionSql = "INSERT INTO admissions (patient_id, ward_name, admitted_by_thread) VALUES (?, ?, ?)";
        String markAdmittedSql = "UPDATE patients SET status = 'ADMITTED' WHERE id = ? AND status <> 'ADMITTED'";

        String normalizedWard = wardName == null ? "" : wardName.trim().toUpperCase();

        try (Connection conn = db.getConnection()) {
            conn.setAutoCommit(false);
            try {
                try (PreparedStatement checkPs = conn.prepareStatement(checkPatientSql)) {
                    checkPs.setInt(1, patientId);
                    try (ResultSet rs = checkPs.executeQuery()) {
                        if (!rs.next()) {
                            conn.rollback();
                            return AdmissionOutcome.PATIENT_NOT_FOUND;
                        }
                        if ("ADMITTED".equals(rs.getString("status"))) {
                            conn.rollback();
                            return AdmissionOutcome.ALREADY_ADMITTED;
                        }
                    }
                }

                int reservedRows;
                try (PreparedStatement reservePs = conn.prepareStatement(reserveBedSql)) {
                    reservePs.setString(1, normalizedWard);
                    reservedRows = reservePs.executeUpdate();
                }

                if (reservedRows == 0) {
                    conn.rollback();
                    return AdmissionOutcome.WARD_FULL;
                }

                int patientRows;
                try (PreparedStatement patientPs = conn.prepareStatement(markAdmittedSql)) {
                    patientPs.setInt(1, patientId);
                    patientRows = patientPs.executeUpdate();
                }

                if (patientRows == 0) {
                    conn.rollback();
                    return AdmissionOutcome.ALREADY_ADMITTED;
                }

                try (PreparedStatement admitPs = conn.prepareStatement(insertAdmissionSql)) {
                    admitPs.setInt(1, patientId);
                    admitPs.setString(2, normalizedWard);
                    admitPs.setString(3, threadName);
                    admitPs.executeUpdate();
                }

                conn.commit();
                return AdmissionOutcome.COMMITTED;
            } catch (SQLException ex) {
                conn.rollback();
                throw ex;
            } finally {
                conn.setAutoCommit(true);
            }
        }
    }

    public List<Doctor> findAllDoctors() throws SQLException {
        String sql = "SELECT id, name, specialty FROM doctors ORDER BY id";
        List<Doctor> doctors = new ArrayList<>();
        try (Connection conn = db.getConnection();
             PreparedStatement ps = conn.prepareStatement(sql);
             ResultSet rs = ps.executeQuery()) {
            while (rs.next()) {
                doctors.add(new Doctor(
                        rs.getInt("id"),
                        rs.getString("name"),
                        rs.getString("specialty")
                ));
            }
        }
        return doctors;
    }

    public List<String> findAllDoctorNames() throws SQLException {
        return findAllDoctors().stream().map(Doctor::name).toList();
    }

    public List<Patient> findAllPatients() throws SQLException {
        String sql = "SELECT id, name, symptoms, priority, status, assigned_doctor FROM patients ORDER BY id DESC";
        List<Patient> patients = new ArrayList<>();
        try (Connection conn = db.getConnection();
             PreparedStatement ps = conn.prepareStatement(sql);
             ResultSet rs = ps.executeQuery()) {
            while (rs.next()) {
                patients.add(new Patient(
                        rs.getInt("id"),
                        rs.getString("name"),
                        rs.getString("symptoms"),
                        Priority.valueOf(rs.getString("priority")),
                        rs.getString("status"),
                        rs.getString("assigned_doctor")
                ));
            }
        }
        return patients;
    }

    public List<Ward> findAllWards() throws SQLException {
        String sql = "SELECT name, total_beds, available_beds FROM wards ORDER BY name";
        List<Ward> wards = new ArrayList<>();
        try (Connection conn = db.getConnection();
             PreparedStatement ps = conn.prepareStatement(sql);
             ResultSet rs = ps.executeQuery()) {
            while (rs.next()) {
                wards.add(new Ward(
                        rs.getString("name"),
                        rs.getInt("total_beds"),
                        rs.getInt("available_beds")
                ));
            }
        }
        return wards;
    }

    public List<AdmissionView> findAdmissionViews() throws SQLException {
        String sql = """
                SELECT a.id, a.patient_id, p.name AS patient_name, a.ward_name, a.admitted_by_thread,
                       FORMATDATETIME(a.admitted_at, 'HH:mm:ss') AS admitted_time
                FROM admissions a
                JOIN patients p ON p.id = a.patient_id
                ORDER BY a.id DESC
                """;
        List<AdmissionView> rows = new ArrayList<>();
        try (Connection conn = db.getConnection();
             PreparedStatement ps = conn.prepareStatement(sql);
             ResultSet rs = ps.executeQuery()) {
            while (rs.next()) {
                rows.add(new AdmissionView(
                        rs.getInt("id"),
                        rs.getInt("patient_id"),
                        rs.getString("patient_name"),
                        rs.getString("ward_name"),
                        rs.getString("admitted_by_thread"),
                        rs.getString("admitted_time")
                ));
            }
        }
        return rows;
    }

    public List<String> findRecentAdmissions() throws SQLException {
        return findAdmissionViews().stream()
                .map(a -> String.format("#%d | Patient: %-18s | Ward: %-7s | By: %s",
                        a.id(), a.patientName(), a.wardName(), a.admittedByThread()))
                .toList();
    }

    public int countPatientsByStatus(String status) throws SQLException {
        String sql = "SELECT COUNT(*) FROM patients WHERE status = ?";
        try (Connection conn = db.getConnection();
             PreparedStatement ps = conn.prepareStatement(sql)) {
            ps.setString(1, status);
            try (ResultSet rs = ps.executeQuery()) {
                return rs.next() ? rs.getInt(1) : 0;
            }
        }
    }
}
