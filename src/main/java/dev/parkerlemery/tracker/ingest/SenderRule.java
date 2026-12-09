package dev.parkerlemery.tracker.ingest;

import java.time.Instant;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

/**
 * A sender the user told the inbox to ignore or trust, keyed by lowercased address and display name. Written only
 * through {@link SenderRuleRepository#upsert}; read-only here.
 */
@Entity
@Table(name = "sender_rules")
public class SenderRule {

	@Id
	private Long id;

	@Column(name = "user_id", nullable = false, updatable = false)
	private Long userId;

	@Column(name = "from_address", nullable = false, updatable = false)
	private String fromAddress;

	@Column(name = "from_name", nullable = false, updatable = false)
	private String fromName;

	@Enumerated(EnumType.STRING)
	@Column(nullable = false)
	private SenderRuleAction action;

	@Column(name = "created_at", nullable = false, updatable = false)
	private Instant createdAt;

	protected SenderRule() {
	}

	public Long getId() {
		return id;
	}

	public Long getUserId() {
		return userId;
	}

	public String getFromAddress() {
		return fromAddress;
	}

	public String getFromName() {
		return fromName;
	}

	public SenderRuleAction getAction() {
		return action;
	}

	public Instant getCreatedAt() {
		return createdAt;
	}

	SenderRuleView toView() {
		return new SenderRuleView(id, fromAddress, fromName, action, createdAt);
	}

}
