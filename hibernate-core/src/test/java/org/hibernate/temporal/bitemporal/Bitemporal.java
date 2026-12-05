package org.hibernate.temporal.bitemporal;

import java.lang.annotation.Retention;
import java.lang.annotation.Target;

import org.hibernate.SessionCreationOption;
import org.hibernate.annotations.Temporal;
import org.hibernate.annotations.TypeBinderType;

import static java.lang.annotation.ElementType.FIELD;
import static java.lang.annotation.ElementType.TYPE;
import static java.lang.annotation.RetentionPolicy.RUNTIME;

/// Marks a bitemporal entity, implemented purely using the
/// [state management SPI][org.hibernate.persister.state.spi.StateManagement].
///
/// A bitemporal entity has two effectivities:
///
/// - a hidden _system_ effectivity, which is managed exactly as for a
///   [temporal][Temporal] entity, using the columns named by the `@Temporal`
///   meta-annotation of this annotation, and which is read as of the instant
///   given by [SessionCreationOption.EffectiveAt], and
/// - a visible _business_ effectivity, which is the half-open period from
///   the value of the field annotated [Effective] until the value of the
///   field annotated [Superseded], where a null end means "until further
///   notice", and which is read as of the instant given by [BusinessTime].
///
/// When no instant is given for an effectivity, the session reads the row
/// which is currently effective.
///
/// The business effectivity is maintained explicitly by the application.
/// The business start and version are not updatable after insertion.
/// The business end remains updatable so that the current period may be
/// closed. At any given pair of instants, there should be at most one
/// effective row for a given identifier.
///
/// Each business period of an entity instance is identified by a _business
/// version_, an integer held by the field annotated [Version], and
/// assigned by the application when it creates the business period. The
/// business version and the [version][jakarta.persistence.Version] of the
/// entity together form a two-part version: the business version identifies
/// the business period, and the version counts revisions of that period in
/// system time. Each row of the mapped table is identified by the identifier
/// of the entity, together with its business version, and with its version,
/// or with its system start if the entity is not versioned.
///
/// For example:
///
/// ```java
/// @Entity
/// @Bitemporal
/// class Contract {
///     @Id Long id;
///     @jakarta.persistence.Version int version;
///     @Bitemporal.Version int businessVersion;
///     @Bitemporal.Effective Instant validFrom;
///     @Bitemporal.Superseded Instant validTo;
///     ...
/// }
/// ```
///
/// Only the [single table][org.hibernate.temporal.TemporalTableStrategy#SINGLE_TABLE]
/// mapping strategy, and only the graph action queue, are supported.
@Temporal
@TypeBinderType(binder = BitemporalBinder.class)
@Target(TYPE)
@Retention(RUNTIME)
public @interface Bitemporal {
	/// Marks the field holding the instant at which the row becomes
	/// effective in business time.
	@Target(FIELD)
	@Retention(RUNTIME)
	@interface Effective {
	}

	/// Marks the field holding the instant at which the row ceases to
	/// be effective in business time, or null if it is effective until
	/// further notice.
	@Target(FIELD)
	@Retention(RUNTIME)
	@interface Superseded {
	}

	/// Marks the field holding the business version, which identifies
	/// a business period of an entity instance.
	@Target(FIELD)
	@Retention(RUNTIME)
	@interface Version {
	}
}
