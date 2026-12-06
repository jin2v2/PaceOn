package com.isixs.paceon.api.user.service;

import static org.mockito.Mockito.*;

import com.isixs.paceon.api.auth.token.RefreshTokenStore;
import com.isixs.paceon.api.common.auth.CurrentUserProvider;
import org.junit.jupiter.api.Test;

class WithdrawUserServiceTest {
    @Test
    void deactivatesBeforeRevokingAllSessions() {
        CurrentUserProvider currentUser = mock(CurrentUserProvider.class);
        UserDeactivationService deactivation = mock(UserDeactivationService.class);
        RefreshTokenStore store = mock(RefreshTokenStore.class);
        when(currentUser.currentUserId()).thenReturn(42);
        var service = new WithdrawUserService(currentUser, deactivation, store);

        service.withdraw();

        var order = inOrder(deactivation, store);
        order.verify(deactivation).deactivate(42);
        order.verify(store).revokeAllForUser(42);
    }

    @Test
    void treatsRedisStorageFailureAsBestEffortAfterDatabaseDeactivation() {
        CurrentUserProvider currentUser = mock(CurrentUserProvider.class);
        UserDeactivationService deactivation = mock(UserDeactivationService.class);
        RefreshTokenStore store = mock(RefreshTokenStore.class);
        when(currentUser.currentUserId()).thenReturn(42);
        doThrow(new com.isixs.paceon.api.common.exception.ApiException(
                com.isixs.paceon.api.common.exception.ErrorCode.AUTH_STORAGE_UNAVAILABLE))
                .when(store).revokeAllForUser(42);
        var service = new WithdrawUserService(currentUser, deactivation, store);

        service.withdraw();
        verify(deactivation).deactivate(42);
    }

    @Test
    void propagatesUnexpectedRedisRuntimeFailure() {
        CurrentUserProvider currentUser = mock(CurrentUserProvider.class);
        UserDeactivationService deactivation = mock(UserDeactivationService.class);
        RefreshTokenStore store = mock(RefreshTokenStore.class);
        when(currentUser.currentUserId()).thenReturn(42);
        RuntimeException failure = new IllegalStateException("unexpected");
        doThrow(failure).when(store).revokeAllForUser(42);
        var service = new WithdrawUserService(currentUser, deactivation, store);

        org.assertj.core.api.Assertions.assertThatThrownBy(service::withdraw)
                .isSameAs(failure);
        verify(deactivation).deactivate(42);
    }
}
