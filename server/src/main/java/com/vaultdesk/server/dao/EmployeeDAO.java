package com.vaultdesk.server.dao;

import com.vaultdesk.server.model.Employee;
import com.vaultdesk.server.security.PasswordService;
import org.springframework.dao.EmptyResultDataAccessException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

@Component
public class EmployeeDAO {
    private final JdbcTemplate jdbc;
    private final PasswordService passwords;

    public EmployeeDAO(JdbcTemplate jdbc, PasswordService passwords) {
        this.jdbc = jdbc;
        this.passwords = passwords;
    }

    public List<Employee> getAllEmployees()
    {
        try {
            List<Map<String,Object>> rows = jdbc.queryForList(
                    "SELECT * FROM employees WHERE active=1");

            List<Employee> employees = new ArrayList<>();

            for (Map<String,Object> row : rows) {
                employees.add(new Employee(
                        ((Number) row.get("id")).intValue(),
                        (String) row.get("name"),
                        (String) row.get("emp_code"),
                        ((Number) row.get("department_id")).intValue(),
                        (String) row.get("designation"),
                        (String) row.get("email"),
                        (String) row.get("phone"),
                        (String) row.get("join_date"),
                        (String) row.get("leave_date"),
                        ((Number) row.get("active")).intValue(),
                        (String) row.get("notes")
                ));
            }
            return employees;
        }
        catch (EmptyResultDataAccessException e)
        {
            return null;
        }
    }

    public List<Employee> getEmployeesByDept(int deptId) {
        try {
            List<Map<String,Object>> rows = jdbc.queryForList(
                    "SELECT * FROM employees WHERE department_id = ? AND active = 1",
                    deptId);
            List<Employee> employees = new ArrayList<>();
            for (Map<String,Object> row : rows) {
                employees.add(new Employee(
                        ((Number) row.get("id")).intValue(),
                        (String) row.get("name"),
                        (String) row.get("emp_code"),
                        ((Number) row.get("department_id")).intValue(),
                        (String) row.get("designation"),
                        (String) row.get("email"),
                        (String) row.get("phone"),
                        (String) row.get("join_date"),
                        (String) row.get("leave_date"),
                        ((Number) row.get("active")).intValue(),
                        (String) row.get("notes")
                ));
            }
            return employees;
        } catch (EmptyResultDataAccessException e) {
            return null;
        }
    }

    public String getDepartmentNameForEmployee(int employeeId) {
        try {
            return jdbc.queryForObject(
                    "SELECT d.name FROM employees e " +
                            "JOIN departments d ON e.department_id = d.id " +
                            "WHERE e.id = ?", String.class, employeeId);
        } catch (EmptyResultDataAccessException e) {
            return null;
        }
    }

    public Employee getEmployeeById(int id)
    {
        try {
            Map<String, Object> row = jdbc.queryForMap(
                    "SELECT * FROM employees where id=?",id);
            return new Employee(
                    ((Number) row.get("id")).intValue(),
                    (String) row.get("name"),
                    (String) row.get("emp_code"),
                    ((Number) row.get("department_id")).intValue(),
                    (String) row.get("designation"),
                    (String) row.get("email"),
                    (String) row.get("phone"),
                    (String) row.get("join_date"),
                    (String) row.get("leave_date"),
                    ((Number) row.get("active")).intValue(),
                    (String) row.get("notes")
            );
        }
        catch (EmptyResultDataAccessException e)
        {
            return null;
        }
    }

    public void saveEmployee(Employee emp)
    {
        jdbc.update(
                "INSERT INTO employees (name, emp_code, department_id, designation, " +
                        "email, phone, join_date, active, notes, username, password_hash, must_change_password) " +
                        "VALUES (?, ?, ?, ?, ?, ?, ?, 1, ?, ?, ?, 1)",
                emp.name(), emp.empCode(), emp.departmentId(), emp.designation(),
                emp.email(), emp.phone(), emp.joinDate(), emp.notes(), emp.email(), passwords.hash("Welcome@123")
        );
    }

    public void forceUpdatePassword(int employeeId, String newHash) {
        jdbc.update("UPDATE employees SET password_hash = ?, must_change_password = 0 WHERE id = ?",
                newHash, employeeId);
    }

    public int deactivateEmployee(int id)
    {
        return jdbc.update("update employees set active=0 where id=?",id);
    }

    public int updateEmployee(Employee emp) {
        return jdbc.update(
                "UPDATE employees SET name=?, emp_code=?, department_id=?, " +
                        "designation=?, email=?, phone=?, notes=? WHERE id=?",
                emp.name(), emp.empCode(), emp.departmentId(),
                emp.designation(), emp.email(), emp.phone(),
                emp.notes(), emp.id()
        );
    }

    public Employee getEmployeeByUsername(String username) {
        try {
            Map<String, Object> row = jdbc.queryForMap(
                    "SELECT * FROM employees WHERE username = ? AND active = 1",
                    username);
            return mapRowToEmployee(row);
        } catch (EmptyResultDataAccessException e) {
            return null;
        }
    }

    public boolean validateEmployeeLogin(String username, String passwordHash) {
        try {
            jdbc.queryForMap(
                    "SELECT * FROM employees WHERE username = ? " +
                            "AND password_hash = ? AND active = 1",
                    username, passwordHash);
            return true;
        } catch (EmptyResultDataAccessException e) {
            return false;
        }
    }

    public int setEmployeeCredentials(int id, String username,
                                      String passwordHash) {
        return jdbc.update(
                "UPDATE employees SET username = ?, password_hash = ?, must_change_password = 1 " +
                        "WHERE id = ?",
                username, passwordHash, id);
    }

    public int changeEmployeePassword(int id, String currentHash,
                                      String newHash) {
        try {
            jdbc.queryForMap(
                    "SELECT id FROM employees WHERE id = ? " +
                            "AND password_hash = ? AND active = 1",
                    id, currentHash);
        } catch (EmptyResultDataAccessException e) {
            return 0;
        }
        return jdbc.update(
                "UPDATE employees SET password_hash = ?, must_change_password = 0 WHERE id = ?",
                newHash, id);
    }
    public boolean mustChangePassword(int id) {
        try {
            Integer v = jdbc.queryForObject(
                    "SELECT must_change_password FROM employees WHERE id = ?", Integer.class, id);
            return v != null && v == 1;
        } catch (Exception e) {
            return false;
        }
    }

    public List<Employee> getInactiveEmployees() {
        try {
            List<Map<String, Object>> rows = jdbc.queryForList(
                    "SELECT * FROM employees WHERE active = 0");
            List<Employee> employees = new ArrayList<>();
            for (Map<String, Object> row : rows) {
                employees.add(mapRowToEmployee(row));
            }
            return employees;
        } catch (Exception e) {
            return new ArrayList<>();
        }
    }

    public int reactivateEmployee(int id) {
        return jdbc.update(
                "UPDATE employees SET active = 1 WHERE id = ?",
                id);
    }

    /** Stored password hash of an active employee, or null when there is no such active account. */
    public String getPasswordHashByUsername(String username) {
        List<String> r = jdbc.query(
                "SELECT password_hash FROM employees WHERE username = ? AND active = 1",
                (rs, i) -> rs.getString(1), username);
        return r.isEmpty() ? null : r.get(0);
    }

    public String getPasswordHash(int id) {
        List<String> r = jdbc.query(
                "SELECT password_hash FROM employees WHERE id = ? AND active = 1",
                (rs, i) -> rs.getString(1), id);
        return r.isEmpty() ? null : r.get(0);
    }

    /** Replaces an old SHA-256 hash with a BCrypt hash. Does not touch must_change_password. */
    public void upgradePasswordHash(int id, String newHash) {
        jdbc.update("UPDATE employees SET password_hash = ? WHERE id = ?", newHash, id);
    }

    private Employee mapRowToEmployee(Map<String, Object> row) {
        return new Employee(
                ((Number) row.get("id")).intValue(),
                (String) row.get("name"),
                (String) row.get("emp_code"),
                row.get("department_id") != null
                        ? ((Number) row.get("department_id"))
                        .intValue() : 0,
                (String) row.get("designation"),
                (String) row.get("email"),
                (String) row.get("phone"),
                (String) row.get("join_date"),
                (String) row.get("leave_date"),
                row.get("active") != null
                        ? ((Number) row.get("active")).intValue() : 0,
                (String) row.get("notes")
        );
    }
}
