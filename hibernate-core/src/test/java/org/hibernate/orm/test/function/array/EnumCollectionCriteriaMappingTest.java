package org.hibernate.orm.test.function.array;

import java.util.List;
import java.util.Set;

import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;

import org.hibernate.query.sqm.spi.NodeBuilder;
import org.hibernate.testing.jdbc.SharedDriverManagerTypeCacheClearingIntegrator;
import org.hibernate.testing.orm.junit.BootstrapServiceRegistry;
import org.hibernate.testing.orm.junit.DialectFeatureChecks;
import org.hibernate.testing.orm.junit.DomainModel;
import org.hibernate.testing.orm.junit.JiraKey;
import org.hibernate.testing.orm.junit.RequiresDialectFeature;
import org.hibernate.testing.orm.junit.SessionFactory;
import org.hibernate.testing.orm.junit.SessionFactoryScope;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

@JiraKey("HHH-19294")
@DomainModel(annotatedClasses = EnumCollectionCriteriaMappingTest.MappedEnums.class)
@SessionFactory
@RequiresDialectFeature(feature = DialectFeatureChecks.SupportsStructuralArrays.class)
@BootstrapServiceRegistry(integrators = SharedDriverManagerTypeCacheClearingIntegrator.class)
class EnumCollectionCriteriaMappingTest {
	@BeforeEach
	void prepareData(SessionFactoryScope scope) {
		scope.inTransaction( session -> session.persist( new MappedEnums( 1, Set.of( Label.B ) ) ) );
	}

	@AfterEach
	void cleanup(SessionFactoryScope scope) {
		scope.getSessionFactory().getSchemaManager().truncate();
	}

	@Test
	@RequiresDialectFeature(feature = DialectFeatureChecks.SupportsArrayIncludes.class)
	void preservesMappedEnumType(SessionFactoryScope scope) {
		scope.inSession( session -> {
			final NodeBuilder cb = (NodeBuilder) session.getCriteriaBuilder();
			final var cq = cb.createQuery( MappedEnums.class );
			final var root = cq.from( MappedEnums.class );
			cq.where( cb.collectionIncludes( root.<Set<Label>>get( "names" ), List.of( Label.B ) ) );
			assertThat( session.createQuery( cq ).getResultList() ).hasSize( 1 );
			cq.where( cb.collectionIncludes( root.<Set<Label>>get( "ordinals" ), List.of( Label.B ) ) );
			assertThat( session.createQuery( cq ).getResultList() ).hasSize( 1 );
			cq.where( cb.collectionIncludes( root.<Set<Label>>get( "names" ), List.of( Label.A ) ) );
			assertThat( session.createQuery( cq ).getResultList() ).isEmpty();
			cq.where( cb.collectionIncludes( root.<Set<Label>>get( "ordinals" ), List.of( Label.A ) ) );
			assertThat( session.createQuery( cq ).getResultList() ).isEmpty();
		} );
	}

	@Entity(name = "MappedEnums")
	static class MappedEnums {
		@Id
		private int id;
		@Enumerated(EnumType.STRING)
		private Set<Label> names;
		@Enumerated(EnumType.ORDINAL)
		private Set<Label> ordinals;

		MappedEnums() {
		}

		MappedEnums(int id, Set<Label> values) {
			this.id = id;
			this.names = values;
			this.ordinals = values;
		}
	}
}
