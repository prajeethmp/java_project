package com.hospital.db;

import org.h2.jdbcx.JdbcConnectionPool;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;

public class DatabaseManager implements AutoCloseable {

    private static final String DEFAULT_URL = "jdbc:h2:file:./data/hospital;LOCK_TIMEOUT=5000";
    private static final String USER = "sa";
    private static final String PASSWORD = "";

    private final JdbcConnectionPool pool;

    public DatabaseManager() {
        this(DEFAULT_URL);
    }

    public DatabaseManager(String jdbcUrl) {
        this.pool = JdbcConnectionPool.create(jdbcUrl, USER, PASSWORD);
        this.pool.setMaxConnections(12);
    }

    public Connection getConnection() throws SQLException {
        return pool.getConnection();
    }

    public void initializeSchema() throws SQLException {
        try (Connection conn = getConnection(); Statement stmt = conn.createStatement()) {
            stmt.execute("""
                    CREATE TABLE IF NOT EXISTS doctors (
                        id INT AUTO_INCREMENT PRIMARY KEY,
                        name VARCHAR(100) NOT NULL,
                        specialty VARCHAR(100) NOT NULL
                    )
                    """);

            stmt.execute("""
                    CREATE TABLE IF NOT EXISTS patients (
                        id INT AUTO_INCREMENT PRIMARY KEY,
                        name VARCHAR(100) NOT NULL,
                        symptoms VARCHAR(255) NOT NULL,
                        priority VARCHAR(20) NOT NULL,
                        status VARCHAR(30) NOT NULL,
                        assigned_doctor VARCHAR(100),
                        created_at TIMESTAMP DEFAULT CURRENT_TIMESTAMP
                    )
                    """);

            stmt.execute("""
                    CREATE TABLE IF NOT EXISTS wards (
                        name VARCHAR(50) PRIMARY KEY,
                        total_beds INT NOT NULL,
                        available_beds INT NOT NULL CHECK (available_beds >= 0)
                    )
                    """);

            stmt.execute("""
                    CREATE TABLE IF NOT EXISTS admissions (
                        id INT AUTO_INCREMENT PRIMARY KEY,
                        patient_id INT NOT NULL,
                        ward_name VARCHAR(50) NOT NULL,
                        admitted_by_thread VARCHAR(80) NOT NULL,
                        admitted_at TIMESTAMP DEFAULT CURRENT_TIMESTAMP,
                        FOREIGN KEY (patient_id) REFERENCES patients(id),
                        FOREIGN KEY (ward_name) REFERENCES wards(name)
                    )
                    """);
        }
        seedInitialDataIfEmpty();
    }

    private void seedInitialDataIfEmpty() throws SQLException {
        try (Connection conn = getConnection()) {
            if (isTableEmpty(conn, "doctors")) {
                String sql = "INSERT INTO doctors (name, specialty) VALUES (?, ?)";
                try (PreparedStatement ps = conn.prepareStatement(sql)) {
                    insertDoctor(ps, "Dr. Asha Rao", "Emergency Medicine");
                    insertDoctor(ps, "Dr. Vikram Mehta", "Cardiology");
                    insertDoctor(ps, "Dr. Priya Nair", "General Medicine");
                }
            }

            if (isTableEmpty(conn, "wards")) {
                String sql = "INSERT INTO wards (name, total_beds, available_beds) VALUES (?, ?, ?)";
                try (PreparedStatement ps = conn.prepareStatement(sql)) {
                    insertWard(ps, "ICU", 2);
                    insertWard(ps, "GENERAL", 5);
                }
            }
        }
    }

    private boolean isTableEmpty(Connection conn, String tableName) throws SQLException {
        try (Statement stmt = conn.createStatement();
             ResultSet rs = stmt.executeQuery("SELECT COUNT(*) FROM " + tableName)) {
            return rs.next() && rs.getInt(1) == 0;
        }
    }

    private void insertDoctor(PreparedStatement ps, String name, String specialty) throws SQLException {
        ps.setString(1, name);
        ps.setString(2, specialty);
        ps.executeUpdate();
    }

    private void insertWard(PreparedStatement ps, String name, int beds) throws SQLException {
        ps.setString(1, name);
        ps.setInt(2, beds);
        ps.setInt(3, beds);
        ps.executeUpdate();
    }

    public void resetDemoData() throws SQLException {
        try (Connection conn = getConnection()) {
            conn.setAutoCommit(false);
            try (Statement stmt = conn.createStatement()) {
                stmt.executeUpdate("DELETE FROM admissions");
                stmt.executeUpdate("DELETE FROM patients");
                stmt.executeUpdate("UPDATE wards SET available_beds = total_beds");
                conn.commit();
            } catch (SQLException ex) {
                conn.rollback();
                throw ex;
            } finally {
                conn.setAutoCommit(true);
            }
        }
    }

    @Override
    public void close() {
        pool.dispose();
    }
}
