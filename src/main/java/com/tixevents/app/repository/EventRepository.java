package com.tixevents.app.repository;

import java.util.Optional;
import java.util.UUID;

import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.Repository;
import org.springframework.data.repository.query.Param;

import com.tixevents.app.entity.Event;


@org.springframework.stereotype.Repository
public interface EventRepository extends Repository<Event, Long> {

    @Query("SELECT e FROM Event e WHERE e.uuid = :uuid")
    Optional<Event> findByUuid(@Param("uuid") UUID uuid);
}
