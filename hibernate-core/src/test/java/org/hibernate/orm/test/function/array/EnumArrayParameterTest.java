package org.hibernate.orm.test.function.array;

import org.hibernate.testing.jdbc.SharedDriverManagerTypeCacheClearingIntegrator;
import org.hibernate.testing.orm.junit.BootstrapServiceRegistry;
import org.hibernate.testing.orm.junit.DialectFeatureChecks;
import org.hibernate.testing.orm.junit.DomainModel;
import org.hibernate.testing.orm.junit.RequiresDialectFeature;
import org.hibernate.testing.orm.junit.SessionFactory;
import org.hibernate.testing.orm.junit.SessionFactoryScope;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;

import static org.junit.jupiter.api.Assertions.assertEquals;

@DomainModel(annotatedClasses = EnumArrayParameterTest.EnumEntity.class)
@SessionFactory
@RequiresDialectFeature(feature = DialectFeatureChecks.SupportsStructuralArrays.class)
@RequiresDialectFeature(feature = DialectFeatureChecks.SupportsArrayContains.class)
@BootstrapServiceRegistry(integrators = SharedDriverManagerTypeCacheClearingIntegrator.class)
class EnumArrayParameterTest {
	@BeforeEach
	void prepareData(SessionFactoryScope scope) {
		scope.inTransaction( session -> {
			final EnumEntity entity = new EnumEntity();
			entity.id = 1L;
			entity.stringValue = Status.A;
			entity.ordinalValue = Status.A;
			session.persist( entity );
		} );
	}

	@AfterEach
	void cleanUp(SessionFactoryScope scope) {
		scope.getSessionFactory().getSchemaManager().truncate();
	}

	@Test
	void stringEnumArrayParameter(SessionFactoryScope scope) {
		scope.inTransaction( session -> {
			final var query = session.createSelectionQuery(
					"select array_contains(:p, e.stringValue) from EnumEntity e", Boolean.class );
			assertEquals( true, query.setParameter( "p", new Status[] { Status.A, Status.B } ).getSingleResult() );
			assertEquals( false, query.setParameter( "p", new Status[] { Status.B, Status.C } ).getSingleResult() );
		} );
	}

	@Test
	void ordinalEnumArrayParameter(SessionFactoryScope scope) {
		scope.inTransaction( session -> {
			final var query = session.createSelectionQuery(
					"select array_contains(:p, e.ordinalValue) from EnumEntity e", Boolean.class );
			assertEquals( true, query.setParameter( "p", new Status[] { Status.A, Status.B } ).getSingleResult() );
			assertEquals( false, query.setParameter( "p", new Status[] { Status.B, Status.C } ).getSingleResult() );
		} );
	}

	@Test
	void mixedEnumArrayParameters(SessionFactoryScope scope) {
		scope.inTransaction( session -> {
			final var query = session.createSelectionQuery(
					"select array_contains(:s, e.stringValue), array_contains(:o, e.ordinalValue) from EnumEntity e",
					Object[].class );
			final Object[] first = query.setParameter( "s", new Status[] { Status.A } )
					.setParameter( "o", new Status[] { Status.B } ).getSingleResult();
			assertEquals( true, first[0] );
			assertEquals( false, first[1] );
			final Object[] second = query.setParameter( "s", new Status[] { Status.C } )
					.setParameter( "o", new Status[] { Status.A } ).getSingleResult();
			assertEquals( false, second[0] );
			assertEquals( true, second[1] );
		} );
	}

	@Test
	void sameParameterInBothMappings(SessionFactoryScope scope) {
		scope.inTransaction( session -> {
			final var query = session.createSelectionQuery(
					"select array_contains(:p, e.stringValue), array_contains(:p, e.ordinalValue) from EnumEntity e",
					Object[].class );
			final Object[] included = query.setParameter( "p", new Status[] { Status.A } ).getSingleResult();
			assertEquals( true, included[0] );
			assertEquals( true, included[1] );
			final Object[] excluded = query.setParameter( "p", new Status[] { Status.B } ).getSingleResult();
			assertEquals( false, excluded[0] );
			assertEquals( false, excluded[1] );
		} );
	}

	@Entity(name = "EnumEntity")
	static class EnumEntity {
		@Id
		Long id;

		@Enumerated(EnumType.STRING)
		Status stringValue;

		@Enumerated(EnumType.ORDINAL)
		Status ordinalValue;
	}

	enum Status {
		A, B, C
	}
}
