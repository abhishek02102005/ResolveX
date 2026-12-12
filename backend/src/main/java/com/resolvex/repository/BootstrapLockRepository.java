package com.resolvex.repository;

import com.resolvex.entity.BootstrapLock;
import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

import java.util.Optional;

@Repository
public interface BootstrapLockRepository extends JpaRepository<BootstrapLock, String> {

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("SELECT b FROM BootstrapLock b WHERE b.lockKey = :lockKey")
    Optional<BootstrapLock> findByLockKeyForUpdate(@Param("lockKey") String lockKey);
}
