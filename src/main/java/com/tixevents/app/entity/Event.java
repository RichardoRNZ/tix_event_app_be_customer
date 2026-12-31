package com.tixevents.app.entity;

import java.util.List;
import java.util.UUID;

import org.hibernate.annotations.Immutable;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.FetchType;
import jakarta.persistence.Id;
import jakarta.persistence.OneToMany;
import jakarta.persistence.Table;
import lombok.Getter;
import lombok.NoArgsConstructor;


@Entity
@Immutable
@Table(name = "events")
@Getter
@NoArgsConstructor
public class Event {

    @Id
    @Column(name = "id", updatable = false, insertable = false)
    private Long id;

    @Column(name = "uuid", updatable = false, insertable = false)
    private UUID uuid;

    @Column(name = "name", updatable = false, insertable = false)
    private String name;

    @OneToMany(mappedBy = "event", fetch = FetchType.LAZY)
    private List<Booking> bookings;
}
