package com.tixevents.app.repository;

import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.Repository;
import org.springframework.data.repository.query.Param;

import com.tixevents.app.entity.SeatDetails;


@org.springframework.stereotype.Repository
public interface SeatDetailsRepository extends Repository<SeatDetails, Long> {

    @Query("SELECT s.id FROM SeatDetails s WHERE s.uuid = :uuid")
    Optional<Long> getIdByUuid(@Param("uuid") UUID uuid);

    @Query("SELECT s FROM SeatDetails s WHERE s.uuid IN :uuids")
    List<SeatDetails> findAllByUuidIn(@Param("uuids") Collection<UUID> uuids);
}
