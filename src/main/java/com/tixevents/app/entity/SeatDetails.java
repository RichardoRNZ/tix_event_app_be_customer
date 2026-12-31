package com.tixevents.app.entity;

import java.math.BigDecimal;
import java.util.UUID;

import org.hibernate.annotations.Immutable;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import lombok.Getter;
import lombok.NoArgsConstructor;


@Entity
@Immutable
@Table(name = "seat_details")
@Getter
@NoArgsConstructor
public class SeatDetails {

    @Id
    @Column(name = "id", updatable = false, insertable = false)
    private Long id;

    @Column(name = "uuid", updatable = false, insertable = false)
    private UUID uuid;

    @Column(name = "price", updatable = false, insertable = false)
    private BigDecimal price;
}
