package org.hibernate.orm.test.mapping.readwrite;

import org.hibernate.cfg.AvailableSettings;
import org.hibernate.dialect.H2Dialect;
import org.hibernate.dialect.sql.ast.spi.OptionalTableUpdateOperationRequest;
import org.hibernate.sql.spi.mutation.MutationOperation;
import org.hibernate.sql.spi.mutation.jdbc.OptionalTableUpdateOperation;
import org.hibernate.testing.orm.junit.Jira;
import org.hibernate.testing.orm.junit.RequiresDialect;
import org.hibernate.testing.orm.junit.ServiceRegistry;
import org.hibernate.testing.orm.junit.Setting;

/// Exercises the separate UPDATE/INSERT/DELETE implementation, also used by Sybase and Spanner.
@Jira("https://hibernate.atlassian.net/browse/HHH-21358")
@RequiresDialect(H2Dialect.class)
@ServiceRegistry(settings = @Setting(name = AvailableSettings.DIALECT,
		value = "org.hibernate.orm.test.mapping.readwrite.ColumnValueTransformerOptionalTableTest$OptionalTableDialect"))
class ColumnValueTransformerOptionalTableTest extends ColumnValueTransformerTest {
	public static class OptionalTableDialect extends H2Dialect {
		@Override
		public MutationOperation createOptionalTableUpdateOperation(OptionalTableUpdateOperationRequest request) {
			return new OptionalTableUpdateOperation( request.mutationTarget(), request.update() );
		}
	}
}
