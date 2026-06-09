package org.hibernate.orm.test.multitenancy.schema;

import java.util.Map;

import org.hibernate.SessionCreationOption;
import org.hibernate.boot.internal.SessionFactoryOptionsCollector;
import org.hibernate.boot.pipeline.internal.SessionFactoryPipeline;
import org.hibernate.boot.spi.MetadataImplementor;
import org.hibernate.context.spi.CurrentTenantIdentifierResolver;
import org.hibernate.engine.spi.SessionFactoryImplementor;
import org.hibernate.internal.util.SerializationHelper;
import org.hibernate.testing.orm.junit.DomainModel;
import org.hibernate.testing.orm.junit.Jira;
import org.hibernate.testing.orm.junit.JiraKey;
import org.hibernate.testing.orm.junit.SessionFactory;
import org.hibernate.testing.orm.junit.SessionFactoryProducer;
import org.hibernate.testing.orm.junit.SessionFactoryScope;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.hibernate.jpa.HibernateHints.HINT_TENANT_ID;
import static org.junit.Assert.assertSame;

/**
 * @author Vlad Mihalcea
 */
@JiraKey(value = "HHH-10964")
@SessionFactory
@DomainModel
public class TenantResolverConfigurationTest implements SessionFactoryProducer {

	private TestCurrentTenantIdentifierResolver currentTenantResolver = new TestCurrentTenantIdentifierResolver();

	@Override
	public SessionFactoryImplementor produceSessionFactory(MetadataImplementor model) {
		final SessionFactoryOptionsCollector optionsCollector = new SessionFactoryOptionsCollector();
		optionsCollector.applyCurrentTenantIdentifierResolver( currentTenantResolver );
		return SessionFactoryPipeline.build( model, optionsCollector );
	}

	@Test
	public void testConfiguration(SessionFactoryScope scope) {
		assertSame(currentTenantResolver, scope.getSessionFactory().getCurrentTenantIdentifierResolver());
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21358")
	void validateSelectedTenant(SessionFactoryScope scope) {
		final var factory = scope.getSessionFactory();
		try ( var session = factory.openSession() ) {
			assertThat( session.getTenantIdentifierValue() ).isEqualTo( "alpha" );
		}
		try ( var session = factory.withOptions().tenantIdentifier( "beta" ).openSession() ) {
			assertThat( session.getTenantIdentifierValue() ).isEqualTo( "beta" );
		}
		assertThatThrownBy( () -> factory.withOptions().tenantIdentifier( "root" ).openSession() )
				.isInstanceOf( SecurityException.class );
		assertThatThrownBy( () -> factory.withStatelessOptions().tenantIdentifier( "root" ).openStatelessSession() )
				.isInstanceOf( SecurityException.class );
		assertThatThrownBy( () -> factory.createEntityManager( new SessionCreationOption.TenantId( "root" ) ) )
				.isInstanceOf( SecurityException.class );
		assertThatThrownBy( () -> factory.createEntityManager( Map.of( HINT_TENANT_ID, "root" ) ) )
				.isInstanceOf( SecurityException.class );
		assertThatThrownBy( () -> factory.withOptions().tenantIdentifier( null ).openSession() )
				.isInstanceOf( SecurityException.class );
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21358")
	void validateResolvedAndRestoredTenant(SessionFactoryScope scope) {
		final var factory = scope.getSessionFactory();
		final byte[] serialized;
		try ( var session = factory.openSession() ) {
			serialized = SerializationHelper.serialize( session );
		}
		currentTenantResolver.allowAlpha = false;
		try {
			assertThatThrownBy( factory::openSession ).isInstanceOf( SecurityException.class );
			assertThatThrownBy( () -> SerializationHelper.deserialize( serialized ) )
					.isInstanceOf( SecurityException.class );
		}
		finally {
			currentTenantResolver.allowAlpha = true;
		}
	}

	private static class TestCurrentTenantIdentifierResolver implements CurrentTenantIdentifierResolver<String> {
		private boolean allowAlpha = true;

		@Override
		public void validateTenantIdentifier(String tenantId) {
			if ( !"beta".equals( tenantId ) && ( !allowAlpha || !"alpha".equals( tenantId ) ) ) {
				throw new SecurityException();
			}
		}

		@Override
		public boolean isRoot(String tenantId) {
			return "root".equals( tenantId );
		}

		@Override
		public boolean validateExistingCurrentSessions() {
			return false;
		}

		@Override
		public String resolveCurrentTenantIdentifier() {
			return "alpha";
		}
	}
}
