package org.hibernate.orm.test.mapping.encrypted;

import org.hibernate.cfg.AvailableSettings;
import org.hibernate.dialect.PostgreSQLDialect;
import org.hibernate.dialect.mutation.spi.MultiTableMutationSupport;
import org.hibernate.testing.orm.junit.RequiresDialect;
import org.hibernate.testing.orm.junit.RequiresDialects;
import org.hibernate.testing.orm.junit.ServiceRegistry;
import org.hibernate.testing.orm.junit.Setting;

@RequiresDialects(@RequiresDialect(PostgreSQLDialect.class))
@ServiceRegistry(settings = {
		@Setting(name = AvailableSettings.ENCRYPTION_KEY, value = EncryptedAttributeTest.KEY),
		@Setting(name = AvailableSettings.DIALECT,
				value = "org.hibernate.orm.test.mapping.encrypted.EncryptedTemporaryTableInsertTest$TemporaryTableDialect")
})
class EncryptedTemporaryTableInsertTest extends EncryptedBulkInsertTest {
	public static class TemporaryTableDialect extends PostgreSQLDialect {
		@Override
		public MultiTableMutationSupport getMultiTableMutationSupport() {
			return MultiTableMutationSupport.LOCAL_TEMPORARY_TABLE;
		}
	}
}
