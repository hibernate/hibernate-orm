package org.hibernate.temporal.bitemporal;

import java.time.Instant;

import jakarta.persistence.EntityAgent;
import jakarta.persistence.EntityManager;

/// Specifies the instant in business time at which instances of
/// [bitemporal][Bitemporal] entities are read in the created session.
/// A `null` instant means the current instant, as does omitting this option.
///
/// This option is not interpreted by Hibernate itself. It is read by
/// [BitemporalMapping] via
/// [org.hibernate.engine.spi.LoadQueryInfluencers#getCustomOption].
public record BusinessTime(Instant instant)
		implements EntityManager.CreationOption, EntityAgent.CreationOption {
}
