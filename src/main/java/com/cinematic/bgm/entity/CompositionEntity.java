package com.cinematic.bgm.entity;

import jakarta.persistence.*;
import java.time.Instant;

@Entity
@Table(name = "compositions", indexes = {
    @Index(name = "idx_comp_user_created", columnList = "user_id, created_at"),
    @Index(name = "idx_comp_user_batch", columnList = "user_id, batch_id")
})
public class CompositionEntity {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "user_id", nullable = false)
    private UserEntity user;

    @Column(nullable = false, length = 120)
    private String title;

    @Column(nullable = false, length = 80)
    private String stem;

    @Column(name = "fingerprint_hash", nullable = false, length = 64)
    private String fingerprintHash;

    @Column(nullable = false, length = 65535, columnDefinition = "TEXT")
    private String fingerprint;

    @Column(name = "notes_input", nullable = false, length = 120)
    private String notesInput;

    @Column(nullable = false)
    private int bpm;

    @Column(nullable = false, length = 20)
    private String mood;

    @Column(nullable = false)
    private int bars;

    @Column(name = "motif_enabled", nullable = false)
    private boolean motifEnabled;

    @Column(name = "motif_length", nullable = false)
    private int motifLength;

    @Column(name = "motif_variation", nullable = false)
    private int motifVariation;

    @Column(name = "add_strings", nullable = false)
    private boolean addStrings;

    @Column(name = "add_cello", nullable = false)
    private boolean addCello;

    @Column(name = "add_pads", nullable = false)
    private boolean addPads;

    @Column(name = "add_bass", nullable = false)
    private boolean addBass;

    @Column(name = "total_notes", nullable = false)
    private int totalNotes;

    @Column(name = "duration_seconds", nullable = false)
    private double durationSeconds;

    @Lob
    @Column(name = "arrangement_json", nullable = false, length = Integer.MAX_VALUE, columnDefinition = "LONGTEXT")
    private String arrangementJson;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    @Column(name = "is_favourite")
    private Boolean favourite = Boolean.FALSE;

    @Column(name = "is_selected")
    private Boolean selected = Boolean.FALSE;

    @Column(name = "batch_id", length = 64)
    private String batchId;

    @Column(name = "variation_label", length = 120)
    private String variationLabel;

    @Column(name = "parent_composition_id")
    private Long parentCompositionId;

    @Column(name = "refinement_note", length = 240)
    private String refinementNote;

    @PrePersist
    void onCreate() {
        if (createdAt == null) {
            createdAt = Instant.now();
        }
        if (favourite == null) {
            favourite = Boolean.FALSE;
        }
        if (selected == null) {
            selected = Boolean.FALSE;
        }
    }

    public Long getId() { return id; }
    public void setId(Long id) { this.id = id; }

    public UserEntity getUser() { return user; }
    public void setUser(UserEntity user) { this.user = user; }

    public String getTitle() { return title; }
    public void setTitle(String title) { this.title = title; }

    public String getStem() { return stem; }
    public void setStem(String stem) { this.stem = stem; }

    public String getFingerprintHash() { return fingerprintHash; }
    public void setFingerprintHash(String fingerprintHash) { this.fingerprintHash = fingerprintHash; }

    public String getFingerprint() { return fingerprint; }
    public void setFingerprint(String fingerprint) { this.fingerprint = fingerprint; }

    public String getNotesInput() { return notesInput; }
    public void setNotesInput(String notesInput) { this.notesInput = notesInput; }

    public int getBpm() { return bpm; }
    public void setBpm(int bpm) { this.bpm = bpm; }

    public String getMood() { return mood; }
    public void setMood(String mood) { this.mood = mood; }

    public int getBars() { return bars; }
    public void setBars(int bars) { this.bars = bars; }

    public boolean isMotifEnabled() { return motifEnabled; }
    public void setMotifEnabled(boolean motifEnabled) { this.motifEnabled = motifEnabled; }

    public int getMotifLength() { return motifLength; }
    public void setMotifLength(int motifLength) { this.motifLength = motifLength; }

    public int getMotifVariation() { return motifVariation; }
    public void setMotifVariation(int motifVariation) { this.motifVariation = motifVariation; }

    public boolean isAddStrings() { return addStrings; }
    public void setAddStrings(boolean addStrings) { this.addStrings = addStrings; }

    public boolean isAddCello() { return addCello; }
    public void setAddCello(boolean addCello) { this.addCello = addCello; }

    public boolean isAddPads() { return addPads; }
    public void setAddPads(boolean addPads) { this.addPads = addPads; }

    public boolean isAddBass() { return addBass; }
    public void setAddBass(boolean addBass) { this.addBass = addBass; }

    public int getTotalNotes() { return totalNotes; }
    public void setTotalNotes(int totalNotes) { this.totalNotes = totalNotes; }

    public double getDurationSeconds() { return durationSeconds; }
    public void setDurationSeconds(double durationSeconds) { this.durationSeconds = durationSeconds; }

    public String getArrangementJson() { return arrangementJson; }
    public void setArrangementJson(String arrangementJson) { this.arrangementJson = arrangementJson; }

    public Instant getCreatedAt() { return createdAt; }
    public void setCreatedAt(Instant createdAt) { this.createdAt = createdAt; }

    public boolean isFavourite() { return Boolean.TRUE.equals(favourite); }
    public void setFavourite(boolean favourite) { this.favourite = favourite; }

    public boolean isSelected() { return Boolean.TRUE.equals(selected); }
    public void setSelected(boolean selected) { this.selected = selected; }

    public String getBatchId() { return batchId; }
    public void setBatchId(String batchId) { this.batchId = batchId; }

    public String getVariationLabel() { return variationLabel; }
    public void setVariationLabel(String variationLabel) { this.variationLabel = variationLabel; }

    public Long getParentCompositionId() { return parentCompositionId; }
    public void setParentCompositionId(Long parentCompositionId) { this.parentCompositionId = parentCompositionId; }

    public String getRefinementNote() { return refinementNote; }
    public void setRefinementNote(String refinementNote) { this.refinementNote = refinementNote; }
}
