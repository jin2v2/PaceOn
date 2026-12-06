package com.isixs.paceon.api.user.service;

import com.isixs.paceon.api.common.exception.ApiException;
import com.isixs.paceon.api.common.exception.ErrorCode;
import com.isixs.paceon.domain.user.entity.User;
import com.isixs.paceon.domain.user.repository.UserRepository;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class UserDeactivationService {
    private final UserRepository users;

    public UserDeactivationService(UserRepository users) {
        this.users = users;
    }

    @Transactional
    public void deactivate(int userId) {
        User user = users.findById(userId).orElseThrow(() -> new ApiException(ErrorCode.UNAUTHORIZED));
        user.deactivate();
    }
}
