package com.dau.labmanagement.server.model.service;

import com.dau.labmanagement.server.model.dao.UserDao;
import com.dau.labmanagement.server.model.entity.AccountStatus;
import com.dau.labmanagement.server.model.entity.UserRole;
import com.dau.labmanagement.server.model.entity.UserRow;
import com.dau.labmanagement.server.model.entity.UserAccountSummary;
import com.dau.labmanagement.shared.security.PasswordHasher;
import org.jdbi.v3.core.Jdbi;

import java.util.List;
import java.util.Objects;

/** Admin-only operations for SC_005 account management. */
public final class AccountManagementService {
    private final Jdbi jdbi;

    public AccountManagementService(Jdbi jdbi) {
        this.jdbi = Objects.requireNonNull(jdbi, "jdbi");
    }

    public List<UserAccountSummary> list(LoginSession actor) {
        requireAdmin(actor);
        return jdbi.withExtension(UserDao.class, UserDao::findActiveUsers);
    }

    public long create(LoginSession actor, String username, String fullName, UserRole role, char[] password) {
        requireAdmin(actor);
        String normalized = username == null ? "" : username.trim();
        String name = fullName == null ? "" : fullName.trim();
        if (normalized.isEmpty() || normalized.length() > 50 || name.isEmpty() || name.length() > 150) {
            throw new IllegalArgumentException("Tên đăng nhập hoặc họ tên không hợp lệ.");
        }
        if (role == null || password == null || password.length < 8) {
            throw new IllegalArgumentException("Chọn vai trò hợp lệ và mật khẩu ít nhất 8 ký tự.");
        }
        String hash = PasswordHasher.hash(password);
        return jdbi.withExtension(UserDao.class, dao -> dao.insert(
                normalized, hash, name, role.toDb(), AccountStatus.ACTIVE.toDb()));
    }

    public void setLocked(LoginSession actor, long userId, boolean locked) {
        requireAdmin(actor);
        if (userId == actor.userId() && locked) {
            throw new IllegalArgumentException("Không thể tự khóa tài khoản đang đăng nhập.");
        }
        int changed = jdbi.withExtension(UserDao.class, dao -> dao.updateStatus(userId,
                (locked ? AccountStatus.LOCKED : AccountStatus.ACTIVE).toDb()));
        requireExisting(changed);
    }

    public void resetPassword(LoginSession actor, long userId, char[] password) {
        requireAdmin(actor);
        if (password == null || password.length < 8) {
            throw new IllegalArgumentException("Mật khẩu phải có ít nhất 8 ký tự.");
        }
        String hash = PasswordHasher.hash(password);
        requireExisting(jdbi.withExtension(UserDao.class, dao -> dao.updatePasswordHash(userId, hash)));
    }

    public void delete(LoginSession actor, long userId) {
        requireAdmin(actor);
        if (userId == actor.userId()) {
            throw new IllegalArgumentException("Không thể xóa tài khoản đang đăng nhập.");
        }
        requireExisting(jdbi.withExtension(UserDao.class, dao -> dao.softDelete(userId)));
    }

    private static void requireAdmin(LoginSession actor) {
        if (actor == null || actor.role() != UserRole.ADMIN) {
            throw new SecurityException("Chỉ Admin được quản lý tài khoản.");
        }
    }

    private static void requireExisting(int changed) {
        if (changed == 0) {
            throw new IllegalArgumentException("Không tìm thấy tài khoản đang hoạt động.");
        }
    }
}
