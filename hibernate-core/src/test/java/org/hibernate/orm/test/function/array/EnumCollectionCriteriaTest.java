package org.hibernate.orm.test.function.array;

import java.time.DayOfWeek;
import java.util.Arrays;
import java.util.Collection;
import java.util.List;
import java.util.Set;

import org.hibernate.query.sqm.produce.function.FunctionArgumentException;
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
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

@JiraKey("HHH-19294")
@DomainModel(annotatedClasses = EntityWithArrays.class)
@SessionFactory
@RequiresDialectFeature(feature = DialectFeatureChecks.SupportsStructuralArrays.class)
@BootstrapServiceRegistry(integrators = SharedDriverManagerTypeCacheClearingIntegrator.class)
class EnumCollectionCriteriaTest {
	@BeforeEach
	void prepareData(SessionFactoryScope scope) {
		scope.inTransaction( session -> {
			var first = new EntityWithArrays( 1L, new String[] { "abc" } );
			first.setTheLabels( Set.of( Label.A ) );
			session.persist( first );
			var second = new EntityWithArrays( 2L, new String[] { "def" } );
			second.setTheLabels( Set.of( Label.B ) );
			session.persist( second );
			session.persist( new EntityWithArrays( 3L, null ) );
		} );
	}

	@AfterEach
	void cleanup(SessionFactoryScope scope) {
		scope.getSessionFactory().getSchemaManager().truncate();
	}

	@Test
	@RequiresDialectFeature(feature = DialectFeatureChecks.SupportsArrayConcat.class)
	void concatenateEnumList(SessionFactoryScope scope) {
		scope.inSession( session -> {
			final NodeBuilder cb = (NodeBuilder) session.getCriteriaBuilder();
			final var cq = cb.createTupleQuery();
			final var root = cq.from( EntityWithArrays.class );
			cq.multiselect( root.get( "id" ), cb.collectionConcat( root.get( "theLabels" ), List.of( Label.A ) ) );
			cq.where( cb.equal( root.get( "id" ), 2L ) );
			final var results = session.createQuery( cq ).getResultList();
			assertThat( results ).hasSize( 1 );
			assertEquals( Set.of( Label.A, Label.B ), Set.copyOf( (Collection<?>) results.get( 0 ).get( 1 ) ) );
		} );
	}

	@Test
	@RequiresDialectFeature(feature = DialectFeatureChecks.SupportsArrayIncludes.class)
	void includeEnumList(SessionFactoryScope scope) {
		scope.inSession( session -> {
			final NodeBuilder cb = (NodeBuilder) session.getCriteriaBuilder();
			final var cq = cb.createQuery( EntityWithArrays.class );
			final var root = cq.from( EntityWithArrays.class );
			cq.where( cb.collectionIncludes( root.get( "theLabels" ), List.of( Label.A ) ) );
			assertThat( session.createQuery( cq ).getResultList() )
					.extracting( EntityWithArrays::getId ).containsExactly( 1L );
		} );
	}

	@Test
	@RequiresDialectFeature(feature = DialectFeatureChecks.SupportsArrayIntersects.class)
	void intersectEnumList(SessionFactoryScope scope) {
		scope.inSession( session -> {
			final NodeBuilder cb = (NodeBuilder) session.getCriteriaBuilder();
			final var cq = cb.createQuery( EntityWithArrays.class );
			final var root = cq.from( EntityWithArrays.class );
			cq.where( cb.collectionIntersects( root.get( "theLabels" ), List.of( Label.A, Label.B ) ) );
			assertThat( session.createQuery( cq ).getResultList() )
					.extracting( EntityWithArrays::getId ).containsExactlyInAnyOrder( 1L, 2L );
		} );
	}

	@Test
	@RequiresDialectFeature(feature = DialectFeatureChecks.SupportsArrayContains.class)
	void containsEnumListLiteral(SessionFactoryScope scope) {
		scope.inSession( session -> {
			final NodeBuilder cb = (NodeBuilder) session.getCriteriaBuilder();
			final var cq = cb.createQuery( EntityWithArrays.class );
			final var root = cq.from( EntityWithArrays.class );
			cq.where( cb.equal( root.get( "id" ), 1L ), cb.collectionContains( List.of( Label.A, Label.B ), cb.literal( Label.A ) ) );
			assertThat( session.createQuery( cq ).getResultList() )
					.extracting( EntityWithArrays::getId ).containsExactly( 1L );
			cq.where( cb.collectionContains( List.of( Label.A, Label.B ), cb.literal( Label.C ) ) );
			assertThat( session.createQuery( cq ).getResultList() ).isEmpty();
		} );
	}

	@Test
	@RequiresDialectFeature(feature = DialectFeatureChecks.SupportsArrayContains.class)
	void containsMappedEnumControl(SessionFactoryScope scope) {
		scope.inSession( session -> {
			final NodeBuilder cb = (NodeBuilder) session.getCriteriaBuilder();
			final var cq = cb.createQuery( EntityWithArrays.class );
			final var root = cq.from( EntityWithArrays.class );
			cq.where( cb.collectionContains( root.<Collection<Label>>get( "theLabels" ), cb.literal( Label.A ) ) );
			assertThat( session.createQuery( cq ).getResultList() )
					.extracting( EntityWithArrays::getId ).containsExactly( 1L );
		} );
	}

	@Test
	@RequiresDialectFeature(feature = DialectFeatureChecks.SupportsArrayConcat.class)
	void concatenatePreservesListOrderAndDuplicates(SessionFactoryScope scope) {
		scope.inSession( session -> {
			final NodeBuilder cb = (NodeBuilder) session.getCriteriaBuilder();
			final var cq = cb.createTupleQuery();
			final var root = cq.from( EntityWithArrays.class );
			cq.multiselect( cb.collectionConcat( List.of( Label.C, Label.A, Label.C ), root.<Set<Label>>get( "theLabels" ) ) );
			cq.where( cb.equal( root.get( "id" ), 2L ) );
			final var result = session.createQuery( cq ).getSingleResult().get( 0 );
			assertEquals( List.of( Label.C, Label.A, Label.C, Label.B ), result );
		} );
	}

	@Test
	@RequiresDialectFeature(feature = DialectFeatureChecks.SupportsArrayIncludes.class)
	void includeReverseAndEmptyList(SessionFactoryScope scope) {
		scope.inSession( session -> {
			final NodeBuilder cb = (NodeBuilder) session.getCriteriaBuilder();
			final var cq = cb.createQuery( EntityWithArrays.class );
			final var root = cq.from( EntityWithArrays.class );
			cq.where( cb.notEqual( root.get( "id" ), 3L ), cb.collectionIncludes( List.of( Label.B ), root.<Set<Label>>get( "theLabels" ) ) );
			assertThat( session.createQuery( cq ).getResultList() )
					.extracting( EntityWithArrays::getId ).containsExactly( 2L );
			cq.where( cb.notEqual( root.get( "id" ), 3L ), cb.collectionIncludes( root.<Set<Label>>get( "theLabels" ), List.<Label>of() ) );
			assertThat( session.createQuery( cq ).getResultList() )
					.extracting( EntityWithArrays::getId ).containsExactlyInAnyOrder( 1L, 2L );
		} );
	}

	@Test
	@RequiresDialectFeature(feature = DialectFeatureChecks.SupportsArrayContains.class)
	void containsNullListElement(SessionFactoryScope scope) {
		scope.inSession( session -> {
			final NodeBuilder cb = (NodeBuilder) session.getCriteriaBuilder();
			final var cq = cb.createQuery( EntityWithArrays.class );
			final var root = cq.from( EntityWithArrays.class );
			cq.where( cb.equal( root.get( "id" ), 1L ), cb.collectionContains( Arrays.asList( Label.A, null ), cb.literal( Label.A ) ) );
			assertThat( session.createQuery( cq ).getResultList() )
					.extracting( EntityWithArrays::getId ).containsExactly( 1L );
		} );
	}

	@Test
	@RequiresDialectFeature(feature = DialectFeatureChecks.SupportsArrayContains.class)
	@SuppressWarnings({"rawtypes", "unchecked"})
	void rejectsIncompatibleLiteralCollection(SessionFactoryScope scope) {
		scope.inSession( session -> {
			final NodeBuilder cb = (NodeBuilder) session.getCriteriaBuilder();
			assertThrows( FunctionArgumentException.class,
					() -> cb.collectionContains( (List) List.of( DayOfWeek.MONDAY ), cb.literal( Label.A ) ) );
		} );
	}
}
