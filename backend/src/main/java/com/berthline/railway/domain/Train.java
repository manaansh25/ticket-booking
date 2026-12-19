package com.berthline.railway.domain;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import jakarta.persistence.Version;
import java.time.Instant;

@Entity
@Table(name = "train")
public class Train {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    /** The public train number; it never changes after creation. */
    @Column(nullable = false, updatable = false, length = 5)
    private String number;

    @Column(nullable = false, length = 100)
    private String name;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 30)
    private TrainCategory category;

    @Column(nullable = false)
    private boolean active = true;

    @Column(name = "source_id")
    private Long sourceId;

    @Version
    private int version;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    protected Train() {
    }

    public Train(String number, String name, TrainCategory category, Instant now) {
        this.number = number;
        this.name = name;
        this.category = category;
        this.createdAt = now;
        this.updatedAt = now;
    }

    public void update(String name, TrainCategory category, boolean active, Instant now) {
        this.name = name;
        this.category = category;
        this.active = active;
        this.updatedAt = now;
    }

    public Long getId() {
        return id;
    }

    public String getNumber() {
        return number;
    }

    public String getName() {
        return name;
    }

    public TrainCategory getCategory() {
        return category;
    }

    public boolean isActive() {
        return active;
    }

    public Long getSourceId() {
        return sourceId;
    }

    public int getVersion() {
        return version;
    }

    public Instant getCreatedAt() {
        return createdAt;
    }

    public Instant getUpdatedAt() {
        return updatedAt;
    }
}
