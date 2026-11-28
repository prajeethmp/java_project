package com.hospital.dao;

import com.hospital.db.DatabaseManager;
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

    public boolean admitPatientToWard(int patientId, String wardName, String threadName) throws SQLException {
        String reserveBedSql = "UPDATE wards SET available_beds = available_beds - 1 WHERE name = ? AND available_beds > 0";
        String insertAdmissionSql = "INSERT INTO admissions (patient_id, ward_name, admitted_by_thread) VALUES (?, ?, ?)";
        String markAdmittedSql = "UPDATE patients SET status = 'ADMITTED' WHERE id = ?";

        try (Connection conn = db.getConnection()) {
            conn.setAutoCommit(false);
            try {
                int updatedRows;
                try (PreparedStatement reservePs = conn.prepareStatement(reserveBedSql)) {
                    reservePs.setString(1, wardName.toUpperCase());
                    updatedRows = reservePs.executeUpdate();
                }

                if (updatedRows == 0) {
                    conn.rollback();
                    return false;
                }

                try (PreparedStatement admitPs = conn.prepareStatement(insertAdmissionSql)) {
                    admitPs.setInt(1, patientId);
                    admitPs.setString(2, wardName.toUpperCase());
                    admitPs.setString(3, threadName);
                    admitPs.executeUpdate();
                }

                try (PreparedStatement patientPs = conn.prepareStatement(markAdmittedSql)) {
                    patientPs.setInt(1, patientId);
                    patientPs.executeUpdate();
                }

                conn.commit();
                return true;
            } catch (SQLException ex) {
                conn.rollback();
                throw ex;
            } finally {
                conn.setAutoCommit(true);
            }
        }
    }

    public List<String> findAllDoctorNames() throws SQLException {
        String sql = "SELECT name FROM doctors ORDER BY id";
        List<String> doctors = new ArrayList<>();
        try (Connection conn = db.getConnection();
             PreparedStatement ps = conn.prepareStatement(sql);
             ResultSet rs = ps.executeQuery()) {
            while (rs.next()) {
                doctors.add(rs.getString("name"));
            }
        }
        return doctors;
    }

    public List<Patient> findAllPatients() throws SQLException {
        String sql = "SELECT id, name, symptoms, priority, status, assigned_doctor FROM patients ORDER BY id";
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

    public List<String> findRecentAdmissions() throws SQLException {
        String sql = """
                SELECT a.id, p.name AS patient_name, a.ward_name, a.admitted_by_thread, a.admitted_at
                FROM admissions a
                JOIN patients p ON p.id = a.patient_id
                ORDER BY a.id
                """;
        List<String> rows = new ArrayList<>();
        try (Connection conn = db.getConnection();
             PreparedStatement ps = conn.prepareStatement(sql);
             ResultSet rs = ps.executeQuery()) {
            while (rs.next()) {
                rows.add(String.format("#%d | Patient: %-18s | Ward: %-7s | By: %s",
                        rs.getInt("id"),
                        rs.getString("patient_name"),
                        rs.getString("ward_name"),
                        rs.getString("admitted_by_thread")));
            }
        }
        return rows;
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
