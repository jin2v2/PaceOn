package com.isixs.paceon.api.auth.service;

import com.isixs.paceon.domain.user.entity.User;
import com.isixs.paceon.domain.user.repository.UserRepository;
import java.time.Instant;
import java.util.Optional;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class GoogleUserService {
    private final UserRepository users;

    public GoogleUserService(UserRepository users) {
        this.users = users;
    }

    @Transactional
    public User findOrCreateByGoogleSub(String googleSub) {
        return users.findByGoogleSub(googleSub)
                .orElseGet(() -> users.saveAndFlush(User.createGoogleUser(googleSub, Instant.now())));
    }

    @Transactional(readOnly = true)
    public Optional<User> findByGoogleSub(String googleSub) {
        return users.findByGoogleSub(googleSub);
    }

    @Transactional(readOnly = true)
    public Optional<User> findById(int userId) {
        return users.findById(userId);
    }
}
