package com.consultai.auth;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

/**
 * JDBC persistence operations for {@code sys_user}.
 */
@Repository
public class UserRepository {

    private final JdbcClient jdbcClient;

    public UserRepository(JdbcClient jdbcClient) {
        this.jdbcClient = jdbcClient;
    }

    public Optional<SysUser> findById(UUID id) {
        return jdbcClient.sql("""
                        SELECT id, username, password_hash, role, status, token_version, created_at, daily_ask_limit
                        FROM sys_user
                        WHERE id = ?
                        """)
                .param(id)
                .query(this::mapRow)
                .optional();
    }

    public Optional<SysUser> findByUsername(String username) {
        return jdbcClient.sql("""
                        SELECT id, username, password_hash, role, status, token_version, created_at, daily_ask_limit
                        FROM sys_user
                        WHERE username = ?
                        """)
                .param(username)
                .query(this::mapRow)
                .optional();
    }

    public List<SysUser> findAll() {
        return jdbcClient.sql("""
                        SELECT id, username, password_hash, role, status, token_version, created_at, daily_ask_limit
                        FROM sys_user
                        ORDER BY created_at DESC
                        """)
                .query(this::mapRow)
                .list();
    }

    public void insert(SysUser user) {
        jdbcClient.sql("""
                        INSERT INTO sys_user (id, username, password_hash, role, status, token_version, created_at, daily_ask_limit)
                        VALUES (?, ?, ?, ?, ?, ?, ?, ?)
                        """)
                .param(user.id())
                .param(user.username())
                .param(user.passwordHash())
                .param(user.role())
                .param(user.status())
                .param(user.tokenVersion())
                .param(user.createdAt())
                .param(user.dailyAskLimit())
                .update();
    }

    public int updatePasswordAndBumpTokenVersion(UUID id, String passwordHash) {
        return jdbcClient.sql("""
                        UPDATE sys_user
                        SET password_hash = ?, token_version = token_version + 1
                        WHERE id = ?
                        """)
                .param(passwordHash)
                .param(id)
                .update();
    }

    public int updateStatus(UUID id, String status, boolean bumpTokenVersion) {
        String sql = bumpTokenVersion
                ? "UPDATE sys_user SET status = ?, token_version = token_version + 1 WHERE id = ?"
                : "UPDATE sys_user SET status = ? WHERE id = ?";
        return jdbcClient.sql(sql)
                .param(status)
                .param(id)
                .update();
    }

    public int updateDailyAskLimit(UUID id, Integer dailyAskLimit) {
        return jdbcClient.sql("UPDATE sys_user SET daily_ask_limit = ? WHERE id = ?")
                .param(dailyAskLimit)
                .param(id)
                .update();
    }

    public long countActiveAdmins() {
        return jdbcClient.sql("""
                        SELECT COUNT(*)
                        FROM sys_user
                        WHERE role = 'ADMIN' AND status = 'ACTIVE'
                        """)
                .query(Long.class)
                .single();
    }

    private SysUser mapRow(ResultSet rs, int rowNum) throws SQLException {
        return new SysUser(
                rs.getObject("id", UUID.class),
                rs.getString("username"),
                rs.getString("password_hash"),
                rs.getString("role"),
                rs.getString("status"),
                rs.getInt("token_version"),
                rs.getObject("created_at", OffsetDateTime.class),
                rs.getObject("daily_ask_limit", Integer.class)
        );
    }
}
