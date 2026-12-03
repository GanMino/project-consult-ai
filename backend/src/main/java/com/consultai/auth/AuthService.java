package com.consultai.auth;

import com.consultai.common.AppException;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;

import java.util.UUID;

/**
 * Handles login, current-user retrieval, and self-service password change.
 */
@Service
public class AuthService {

    private static final String INVALID_CREDENTIALS_MSG = "用户名或密码错误";

    private final UserRepository userRepository;
    private final PasswordEncoder passwordEncoder;
    private final JwtService jwtService;

    public AuthService(UserRepository userRepository, PasswordEncoder passwordEncoder, JwtService jwtService) {
        this.userRepository = userRepository;
        this.passwordEncoder = passwordEncoder;
        this.jwtService = jwtService;
    }

    public LoginResponse login(LoginRequest request) {
        SysUser user = userRepository.findByUsername(request.username().trim())
                .orElseThrow(() -> AppException.unauthorized("INVALID_CREDENTIALS", INVALID_CREDENTIALS_MSG));

        if (!passwordEncoder.matches(request.password(), user.passwordHash())) {
            throw AppException.unauthorized("INVALID_CREDENTIALS", INVALID_CREDENTIALS_MSG);
        }
        if (!"ACTIVE".equals(user.status())) {
            throw AppException.unauthorized("USER_DISABLED", "账号已被禁用");
        }

        String token = jwtService.issueToken(user);
        return new LoginResponse(token, user.toProfile());
    }

    public UserProfile getCurrentUser(UUID userId) {
        return userRepository.findById(userId)
                .orElseThrow(() -> AppException.unauthorized("UNAUTHORIZED", "用户不存在"))
                .toProfile();
    }

    public void changePassword(UUID userId, ChangePasswordRequest request) {
        SysUser user = userRepository.findById(userId)
                .orElseThrow(() -> AppException.unauthorized("UNAUTHORIZED", "用户不存在"));

        if (!passwordEncoder.matches(request.oldPassword(), user.passwordHash())) {
            throw AppException.badRequest("INVALID_OLD_PASSWORD", "原密码错误");
        }
        String newHash = passwordEncoder.encode(request.newPassword());
        userRepository.updatePasswordAndBumpTokenVersion(user.id(), newHash);
    }
}
