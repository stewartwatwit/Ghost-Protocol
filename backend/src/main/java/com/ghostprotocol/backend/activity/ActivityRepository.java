package com.ghostprotocol.backend.activity;

import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.time.Instant;

public interface ActivityRepository extends JpaRepository<Activity, Long> {

    /** Does nothing if the activity is already saved, waiting first for anyone still saving it. */
    @Modifying
    @Query(nativeQuery = true, value = """
            insert into activity (bungie_instance_id, activity_hash, mode, period, is_private,
                pgcr_status, pgcr_fetch_attempts, created_at, updated_at)
            values (:instanceId, :activityHash, :mode, :period, :isPrivate, 'summary_only', 0,
                current_timestamp, current_timestamp)
            on conflict do nothing""")
    void insertIfMissing(@Param("instanceId") Long instanceId, @Param("activityHash") Long activityHash,
            @Param("mode") Integer mode, @Param("period") Instant period, @Param("isPrivate") boolean isPrivate);

    /** Holds the activity's row until the transaction ends, so saves of it run one at a time. */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    Activity findByBungieInstanceId(Long bungieInstanceId);
}
