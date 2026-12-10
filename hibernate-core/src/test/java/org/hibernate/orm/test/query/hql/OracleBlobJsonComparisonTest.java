package org.hibernate.orm.test.query.hql;

import org.hibernate.boot.model.TypeContributor;
import org.hibernate.boot.model.TypeContributions;
import org.hibernate.metamodel.mapping.BasicValuedModelPart;
import org.hibernate.service.ServiceRegistry;
import org.hibernate.testing.orm.junit.BootstrapServiceRegistry;
import org.hibernate.testing.orm.junit.BootstrapServiceRegistry.JavaService;
import org.hibernate.testing.orm.junit.SessionFactoryScope;
import org.hibernate.type.descriptor.jdbc.OracleJsonBlobJdbcType;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertSame;

/// Exercise BLOB JSON storage even when the Oracle server supports native JSON.
/// This does not substitute for verification on an Oracle 19c server.
///
/// @author Steve Ebersole
@BootstrapServiceRegistry(javaServices = @JavaService(role = TypeContributor.class, impl = OracleBlobJsonComparisonTest.BlobJsonTypes.class))
public class OracleBlobJsonComparisonTest extends OracleJsonComparisonTest {
	@Override
	protected boolean bindsMapAsNativeOson() {
		return false;
	}

	@Test
	void usesBlobJsonMapping(SessionFactoryScope scope) {
		final var mapping = (BasicValuedModelPart) scope.getSessionFactory().getMappingMetamodel()
				.getEntityDescriptor( Document.class ).findAttributeMapping( "document" );
		assertSame( OracleJsonBlobJdbcType.INSTANCE, mapping.getJdbcMapping().getJdbcType() );
	}

	/// Register the BLOB JSON mapping after dialect contributions.
	///
	/// @author Steve Ebersole
	public static class BlobJsonTypes implements TypeContributor {
		@Override
		public void contribute(TypeContributions typeContributions, ServiceRegistry serviceRegistry) {
			typeContributions.contributeJdbcType( OracleJsonBlobJdbcType.INSTANCE );
		}
	}
}
