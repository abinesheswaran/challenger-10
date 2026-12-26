package com.challenger.urlshortener.repository;

import jakarta.persistence.*;

import java.time.Instant;

/**
 * 📦 ENTITY: a Java class that maps to a database TABLE.
 *   one object of ShortUrl  =  one ROW in table "short_url"
 *   one field               =  one COLUMN
 *
 * Hibernate reads these annotations and writes the SQL for us.
 */
@Entity
@Table(name = "short_url")
public class ShortUrl {

    // Primary key. IDENTITY = Postgres auto-generates 1, 2, 3...
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(nullable = false, unique = true, length = 10)
    private String code;

    @Column(name = "long_url", nullable = false, length = 2048)
    private String longUrl;

    @Column(name = "created_at", nullable = false)
    private Instant createdAt;

    // JPA REQUIRES an empty constructor: Hibernate uses it to create objects from DB rows.
    protected ShortUrl() {}

    public ShortUrl(String code, String longUrl) {
        this.code = code;
        this.longUrl = longUrl;
        this.createdAt = Instant.now();
    }

    public Long getId() { return id; }
    public String getCode() { return code; }
    public String getLongUrl() { return longUrl; }
    public Instant getCreatedAt() { return createdAt; }
}
