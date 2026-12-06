package com.isixs.paceon.domain.user.repository;

import com.isixs.paceon.domain.user.entity.User;
import jakarta.persistence.LockModeType;
import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface UserRepository extends JpaRepository<User, Integer> {
    Optional<User> findByGoogleSub(String googleSub);

    @Query("SELECT COUNT(user) > 0 FROM User user WHERE LOWER(TRIM(user.nickname)) = LOWER(TRIM(:nickname))")
    boolean existsByNicknameIgnoreCase(@Param("nickname") String nickname);

    @Query("""
            SELECT COUNT(user) > 0
            FROM User user
            WHERE LOWER(TRIM(user.nickname)) = LOWER(TRIM(:nickname))
              AND user.id <> :userId
            """)
    boolean existsByNicknameIgnoreCaseExcludingUser(@Param("nickname") String nickname,
                                                    @Param("userId") Integer userId);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("SELECT user FROM User user WHERE user.id = :userId")
    Optional<User> findByIdForUpdate(@Param("userId") Integer userId);
}
