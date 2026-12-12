package org.hibernate.orm.test.type.temporal.preservation;

import jakarta.persistence.Cacheable;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import jakarta.persistence.Version;

import org.hibernate.annotations.Cache;
import org.hibernate.annotations.CacheConcurrencyStrategy;
import org.hibernate.dialect.H2Dialect;
import org.hibernate.dialect.PostgreSQLDialect;
import org.hibernate.testing.orm.junit.Jira;
import org.hibernate.testing.orm.junit.RequiresDialect;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

import static org.assertj.core.api.Assertions.assertThat;

/// Ordinary scalar preflight proves the adapter honours READ_WRITE envelopes,
/// insert publication, update and rollback before temporal failures are attributed.
///
/// @author Steve Ebersole
@RequiresDialect(value = H2Dialect.class, matchSubTypes = false)
@RequiresDialect(value = PostgreSQLDialect.class, matchSubTypes = false)
class TemporalPreservationCacheStorageTests {
	@ParameterizedTest
	@EnumSource(TemporalPreservationCacheRegionFactory.Mode.class)
	@Jira("https://hibernate.atlassian.net/browse/HHH-21087")
	void ordinaryReadWriteLifecycle(TemporalPreservationCacheRegionFactory.Mode mode) {
		try ( var scope = new TemporalPreservationCacheScope( mode, Scalar.class ) ) {
			var region = scope.entityRegion( Scalar.class );
			scope.measure( "insert" );
			scope.factory.inTransaction( session -> {
				var row = new Scalar();
				row.id = 1;
				row.label = "first";
				session.persist( row );
			} );
			scope.published( region );
			assertThat( scope.factory.getCache().containsEntity( Scalar.class, 1 ) ).isTrue();
			scope.measure( "write-hit" );
			scope.factory.inTransaction( session -> assertThat( session.find( Scalar.class, 1 ).label ).isEqualTo( "first" ) );
			scope.hit( region, "tp_pc_scalar" );
			scope.measure( "update" );
			scope.factory.inTransaction( session -> session.find( Scalar.class, 1 ).label = "committed" );
			assertThat( scope.mutations( "tp_pc_scalar" ) ).isPositive();
			scope.measure( "updated-read" );
			scope.factory.inTransaction( session -> assertThat( session.find( Scalar.class, 1 ).label ).isEqualTo( "committed" ) );
			scope.measure( "rollback" );
			try ( var session = scope.factory.openSession() ) {
				session.beginTransaction();
				session.find( Scalar.class, 1 ).label = "uncommitted";
				session.flush();
				assertThat( scope.mutations( "tp_pc_scalar" ) ).isPositive();
				assertThat( scope.factory.getCache().containsEntity( Scalar.class, 1 ) ).isFalse();
				session.getTransaction().rollback();
			}
			scope.measure( "after-rollback" );
			scope.factory.inTransaction( session -> assertThat( session.find( Scalar.class, 1 ).label ).isEqualTo( "committed" ) );
			scope.factory.getCache().evictEntityData( Scalar.class );
			scope.measure( "database-origin" );
			scope.factory.inTransaction( session -> assertThat( session.find( Scalar.class, 1 ).label ).isEqualTo( "committed" ) );
			scope.populated( region, "tp_pc_scalar" );
			scope.measure( "database-hit" );
			scope.factory.inTransaction( session -> assertThat( session.find( Scalar.class, 1 ).label ).isEqualTo( "committed" ) );
			scope.hit( region, "tp_pc_scalar" );
		}
	}

	@Entity(name = "PcScalar")
	@Table(name = "tp_pc_scalar")
	@Cacheable
	@Cache(usage = CacheConcurrencyStrategy.READ_WRITE, region = "tp_pc_scalar")
	static class Scalar {
		@Id
		int id;
		@Version
		int version;
		String label;
	}
}
