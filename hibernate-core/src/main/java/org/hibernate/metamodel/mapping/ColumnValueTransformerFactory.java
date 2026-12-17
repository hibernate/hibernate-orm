package org.hibernate.metamodel.mapping;

import org.hibernate.Incubating;
import org.hibernate.SPI;
import org.hibernate.engine.spi.SessionFactoryImplementor;

import static org.hibernate.SPI.Role.IMPLEMENT;
import static org.hibernate.SPI.Role.SUPPLY;
import static org.hibernate.SPI.Role.USE;

/// Supplies the [ColumnValueTransformer] for a column when building the
/// runtime mapping of a session factory. A transformer which needs no
/// factory-specific state may be supplied directly.
///
/// @since 8.1
@Incubating(since = "8.1")
@SPI({ USE, IMPLEMENT, SUPPLY })
@FunctionalInterface
public interface ColumnValueTransformerFactory {
	/// The transformation to use in the runtime mapping of the given factory.
	ColumnValueTransformer forSessionFactory(SessionFactoryImplementor factory);
}
