package org.hibernate.orm.test.tenantid;

import org.hibernate.annotations.Filter;
import org.hibernate.annotations.FilterDef;
import org.hibernate.annotations.TenantId;
import org.hibernate.boot.internal.SessionFactoryOptionsCollector;
import org.hibernate.boot.pipeline.internal.SessionFactoryPipeline;
import org.hibernate.boot.spi.MetadataImplementor;
import org.hibernate.cfg.SchemaToolingSettings;
import org.hibernate.context.spi.CurrentTenantIdentifierResolver;
import org.hibernate.engine.spi.SessionFactoryImplementor;
import org.hibernate.testing.orm.junit.DomainModel;
import org.hibernate.testing.orm.junit.Jira;
import org.hibernate.testing.orm.junit.ServiceRegistry;
import org.hibernate.testing.orm.junit.SessionFactory;
import org.hibernate.testing.orm.junit.SessionFactoryProducer;
import org.hibernate.testing.orm.junit.SessionFactoryScope;
import org.hibernate.testing.orm.junit.Setting;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import jakarta.persistence.Entity;
import jakarta.persistence.FetchType;
import jakarta.persistence.Id;
import jakarta.persistence.ManyToOne;

import static org.assertj.core.api.Assertions.assertThat;

@DomainModel(annotatedClasses = {
		TenantIdQueryOnlyFilterTest.Owner.class,
		TenantIdQueryOnlyFilterTest.Target.class
})
@SessionFactory
@ServiceRegistry(settings = @Setting(name = SchemaToolingSettings.HBM2DDL_AUTO, value = "create-drop"))
class TenantIdQueryOnlyFilterTest implements SessionFactoryProducer {
	private String currentTenant = "mine";

	@Override
	public SessionFactoryImplementor produceSessionFactory(MetadataImplementor model) {
		final var optionsCollector = new SessionFactoryOptionsCollector();
		optionsCollector.applyCurrentTenantIdentifierResolver( new CurrentTenantIdentifierResolver<String>() {
			@Override
			public String resolveCurrentTenantIdentifier() {
				return currentTenant;
			}

			@Override
			public boolean validateExistingCurrentSessions() {
				return false;
			}
		} );
		return SessionFactoryPipeline.build( model, optionsCollector );
	}

	@BeforeAll
	void prepare(SessionFactoryScope scope) {
		for ( long id = 1; id <= 2; id++ ) {
			currentTenant = id == 1 ? "mine" : "yours";
			var target = new Target();
			target.id = id;
			target.name = currentTenant;
			var owner = new Owner();
			owner.id = id;
			owner.target = target;
			scope.inTransaction( session -> {
				session.persist( target );
				session.persist( owner );
			} );
		}
	}

	@AfterAll
	void cleanup(SessionFactoryScope scope) {
		scope.dropData();
	}

	@ParameterizedTest
	@CsvSource({
			"mine,1,find", "mine,1,fetch", "mine,1,join",
			"yours,2,find", "yours,2,fetch", "yours,2,join"
	})
	@Jira("https://hibernate.atlassian.net/browse/HHH-21338")
	void associationLoadingPreservesTenantIsolation(
			String tenant,
			long id,
			String loading,
			SessionFactoryScope scope
	) {
		currentTenant = tenant;
		scope.inTransaction( session -> {
			session.enableFilter( "queryOnly" );
			if ( loading.equals( "join" ) ) {
				assertThat( session.createQuery(
						"select t.name from TenantFilterOwner o join o.target t",
						String.class
				).getResultList() ).containsExactly( tenant );
			}
			else {
				var owner = loading.equals( "find" )
						? session.find( Owner.class, id )
						: session.createQuery(
								"from TenantFilterOwner o join fetch o.target",
								Owner.class
						).getSingleResult();
				assertThat( owner.target.getName() ).isEqualTo( tenant );
			}
			assertThat( session.find( Target.class, id == 1 ? 2L : 1L ) ).isNull();
			assertThat( session.createQuery( "from TenantFilterTarget", Target.class ).getResultList() ).isEmpty();
		} );
	}

	@Entity(name = "TenantFilterOwner")
	static class Owner {
		@Id
		Long id;
		@TenantId
		String tenant;
		@ManyToOne(fetch = FetchType.LAZY)
		Target target;
	}

	@Entity(name = "TenantFilterTarget")
	@FilterDef(name = "queryOnly", defaultCondition = "1=0")
	@Filter(name = "queryOnly")
	static class Target {
		@Id
		Long id;
		@TenantId
		String tenant;
		String name;

		public String getName() {
			return name;
		}
	}
}
