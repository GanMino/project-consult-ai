package com.consultai.auth;

import com.consultai.common.AppException;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;

import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.UUID;

/**
 * Administrator operations for managing user accounts.
 */
@Service
public class UserService {

    private final UserRepository userRepository;
    private final PasswordEncoder passwordEncoder;

    public UserService(UserRepository userRepository, PasswordEncoder passwordEncoder) {
        this.userRepository = userRepository;
        this.passwordEncoder = passwordEncoder;
    }

    public List<UserProfile> listUsers() {
        return userRepository.findAll().stream()
                .map(SysUser::toProfile)
                .toList();
    }

    public UserProfile createUser(CreateUserRequest request) {
        String username = request.username().trim();
        if (userRepository.findByUsername(username).isPresent()) {
            throw AppException.conflict("USERNAME_EXISTS", "用户名已存在");
        }
        Integer dailyAskLimit = normalizeDailyAskLimit(request.dailyAskLimit());
        SysUser user = new SysUser(
                UUID.randomUUID(),
                username,
                passwordEncoder.encode(request.password()),
                request.role(),
                "ACTIVE",
                1,
                OffsetDateTime.now(ZoneOffset.UTC),
                dailyAskLimit
        );
        try {
            userRepository.insert(user);
        } catch (DuplicateKeyException ex) {
            throw AppException.conflict("USERNAME_EXISTS", "用户名已存在");
        }
        return user.toProfile();
    }

    public UserProfile updateStatus(UUID targetUserId, String newStatus, UUID operatorUserId) {
        SysUser target = userRepository.findById(targetUserId)
                .orElseThrow(() -> AppException.notFound("USER_NOT_FOUND", "用户不存在"));

        if ("DISABLED".equals(newStatus)) {
            if (targetUserId.equals(operatorUserId)) {
                throw AppException.badRequest("CANNOT_DISABLE_SELF", "不能禁用当前登录的管理员账号");
            }
            if ("ADMIN".equals(target.role()) && "ACTIVE".equals(target.status())
                    && userRepository.countActiveAdmins() <= 1) {
                throw AppException.badRequest("LAST_ADMIN_PROTECTED", "系统至少需要保留一个启用状态的管理员账号");
            }
            userRepository.updateStatus(targetUserId, "DISABLED", true);
        } else {
            userRepository.updateStatus(targetUserId, "ACTIVE", false);
        }

        return userRepository.findById(targetUserId)
                .orElseThrow(() -> AppException.notFound("USER_NOT_FOUND", "用户不存在"))
                .toProfile();
    }

    public UserProfile updateQuota(UUID targetUserId, Integer dailyAskLimit) {
        userRepository.findById(targetUserId)
                .orElseThrow(() -> AppException.notFound("USER_NOT_FOUND", "用户不存在"));
        Integer normalized = normalizeDailyAskLimit(dailyAskLimit);
        userRepository.updateDailyAskLimit(targetUserId, normalized);
        return userRepository.findById(targetUserId)
                .orElseThrow(() -> AppException.notFound("USER_NOT_FOUND", "用户不存在"))
                .toProfile();
    }

    public void resetPassword(UUID targetUserId, String newPassword) {
        SysUser target = userRepository.findById(targetUserId)
                .orElseThrow(() -> AppException.notFound("USER_NOT_FOUND", "用户不存在"));
        String encoded = passwordEncoder.encode(newPassword);
        userRepository.updatePasswordAndBumpTokenVersion(target.id(), encoded);
    }

    private Integer normalizeDailyAskLimit(Integer raw) {
        if (raw == null) {
            return null;
        }
        if (raw < 1 || raw > 100_000) {
            throw AppException.badRequest(
                    "INVALID_DAILY_LIMIT",
                    "每日提问上限须为 1 至 100000 之间的正整数，或留空表示不限"
            );
        }
        return raw;
    }
}
