package org.hibernate.metamodel.mapping.transform.spi;

import jakarta.annotation.Nonnull;

import org.hibernate.Incubating;
import org.hibernate.SPI;
import org.hibernate.engine.spi.SessionFactoryImplementor;
import org.hibernate.mapping.Column;

import static org.hibernate.SPI.Role.IMPLEMENT;
import static org.hibernate.SPI.Role.SUPPLY;
import static org.hibernate.SPI.Role.USE;

/// Supplies a [ColumnValueTransformer] when building the runtime mapping
/// of a session factory. Register the factory at boot time using
/// [Column#setValueTransformerFactory]. For a transformer shared by all
/// session factories, use [Column#setValueTransformer] instead.
///
/// @since 8.1
@Incubating(since = "8.1")
@SPI({ USE, IMPLEMENT, SUPPLY })
@FunctionalInterface
public interface ColumnValueTransformerFactory {
	/// The transformation to use in the runtime mapping of the given factory.
	@Nonnull ColumnValueTransformer forSessionFactory(@Nonnull SessionFactoryImplementor factory);
}
