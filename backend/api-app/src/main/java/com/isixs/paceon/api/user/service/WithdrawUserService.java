package com.isixs.paceon.api.user.service;

import com.isixs.paceon.api.auth.token.RefreshTokenStore;
import com.isixs.paceon.api.common.auth.CurrentUserProvider;
import com.isixs.paceon.api.common.exception.ApiException;
import com.isixs.paceon.api.common.exception.ErrorCode;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

@Service
public class WithdrawUserService {
    private static final Logger log = LoggerFactory.getLogger(WithdrawUserService.class);

    private final CurrentUserProvider currentUser;
    private final UserDeactivationService deactivation;
    private final RefreshTokenStore refreshStore;

    public WithdrawUserService(CurrentUserProvider currentUser, UserDeactivationService deactivation,
                               RefreshTokenStore refreshStore) {
        this.currentUser = currentUser;
        this.deactivation = deactivation;
        this.refreshStore = refreshStore;
    }

    public void withdraw() {
        int userId = currentUser.currentUserId();
        deactivation.deactivate(userId);
        try {
            refreshStore.revokeAllForUser(userId);
        } catch (ApiException exception) {
            if (exception.code() != ErrorCode.AUTH_STORAGE_UNAVAILABLE) {
                throw exception;
            }
            log.warn("Refresh session cleanup failed after user deactivation. userId={}", userId, exception);
        }
    }
}
