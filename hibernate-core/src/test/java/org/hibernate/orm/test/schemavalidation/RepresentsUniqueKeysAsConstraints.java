package org.hibernate.orm.test.schemavalidation;

import org.hibernate.dialect.Dialect;
import org.hibernate.dialect.unique.spi.UniqueKeyRepresentation;
import org.hibernate.dialect.unique.spi.UniqueKeyRepresentationRequest;
import org.hibernate.testing.orm.junit.DialectFeatureCheck;

/// Whether the dialect maps a plain `@UniqueConstraint` to a unique key, rather than to a
/// unique index, as Spanner does. Unique key validation only applies to unique keys.
public class RepresentsUniqueKeysAsConstraints implements DialectFeatureCheck {
	@Override
	public boolean apply(Dialect dialect) {
		return dialect.getUniqueDelegate()
				.representation( new UniqueKeyRepresentationRequest( false, false, false ) )
				== UniqueKeyRepresentation.CONSTRAINT;
	}
}
