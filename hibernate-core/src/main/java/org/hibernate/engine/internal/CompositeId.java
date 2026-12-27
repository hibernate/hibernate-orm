package org.hibernate.engine.internal;

import java.io.Serializable;

import org.hibernate.engine.spi.SharedSessionContractImplementor;
import org.hibernate.type.ComponentType;
import org.hibernate.type.Type;

/// An entity or collection key may be needed before a joined target has
/// been hydrated. Keep the domain identifier, but use the foreign keys
/// from the row for equality and hashing in that case.
public record CompositeId(Object id, Object[] values) implements Serializable {
	public static Object forKey(Object id, Type keyType, SharedSessionContractImplementor session) {
		if ( id != null && !( id instanceof CompositeId )
				&& keyType instanceof ComponentType type && type.canUseForeignKeyForComparison() ) {
			final var values = type.getLoadingIdentifierValues( id, session );
			if ( values != null ) {
				return new CompositeId( id, values );
			}
		}
		return id;
	}

	public static Object domainValue(Object id) {
		return id instanceof CompositeId composite ? composite.id() : id;
	}

	public static Object comparisonValue(Object id) {
		return id instanceof CompositeId composite ? composite.values() : id;
	}
}
