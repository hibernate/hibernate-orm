package org.hibernate.orm.test.batchfetch;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.ManyToOne;
import org.hibernate.Hibernate;
import org.hibernate.annotations.Fetch;
import org.hibernate.annotations.FetchMode;
import org.hibernate.annotations.processing.Exclude;
import org.hibernate.cfg.AvailableSettings;
import org.hibernate.testing.orm.junit.DomainModel;
import org.hibernate.testing.orm.junit.Jira;
import org.hibernate.testing.orm.junit.ServiceRegistry;
import org.hibernate.testing.orm.junit.SessionFactory;
import org.hibernate.testing.orm.junit.SessionFactoryScope;
import org.hibernate.testing.orm.junit.Setting;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.Objects;

import static org.assertj.core.api.Assertions.assertThat;

@DomainModel(annotatedClasses = {
		BatchFetchCompositeIdHydrationTest.Target.class,
		BatchFetchCompositeIdHydrationTest.DualMapped.class,
		BatchFetchCompositeIdHydrationTest.DualMappedOwner.class,
		BatchFetchCompositeIdHydrationTest.AssociationId.class,
		BatchFetchCompositeIdHydrationTest.AssociationIdOwner.class
})
@ServiceRegistry(settings = @Setting(name = AvailableSettings.DEFAULT_BATCH_FETCH_SIZE, value = "16"))
@SessionFactory(useCollectingStatementInspector = true)
@Jira("https://hibernate.atlassian.net/browse/HHH-20781")
@Exclude
public class BatchFetchCompositeIdHydrationTest {

	@BeforeAll
	void setUp(SessionFactoryScope scope) {
		scope.inTransaction( session -> {
			for ( long id = 1; id <= 4; id++ ) {
				final var target = new Target();
				target.id = id;
				target.name = "target-" + id;
				session.persist( target );

				final var dualMapped = new DualMapped();
				dualMapped.targetId = id;
				dualMapped.scopeId = 10L;
				dualMapped.target = target;
				dualMapped.payload = "value-" + id;
				session.persist( dualMapped );
				final var dualMappedOwner = new DualMappedOwner();
				dualMappedOwner.id = id;
				dualMappedOwner.dualMapped = dualMapped;
				session.persist( dualMappedOwner );

				final var associationId = new AssociationId();
				associationId.target = target;
				associationId.scopeId = 10L;
				associationId.payload = "value-" + id;
				session.persist( associationId );
				final var associationIdOwner = new AssociationIdOwner();
				associationIdOwner.id = id;
				associationIdOwner.associationId = associationId;
				session.persist( associationIdOwner );
			}
		} );
	}

	@AfterAll
	void tearDown(SessionFactoryScope scope) {
		scope.dropData();
	}

	@Test
	void testIdColumnMappedTwice(SessionFactoryScope scope) {
		final var statementInspector = scope.getCollectingStatementInspector();
		statementInspector.clear();
		scope.inTransaction( session -> {
			final var owners = session.createQuery( "from DualMappedOwner o order by o.id", DualMappedOwner.class )
					.getResultList();
			assertThat( owners ).extracting( o -> o.dualMapped.targetId ).containsExactly( 1L, 2L, 3L, 4L );
			assertThat( owners ).extracting( o -> o.dualMapped.target.id ).containsExactly( 1L, 2L, 3L, 4L );
			assertThat( owners ).extracting( o -> o.dualMapped.payload )
					.containsExactly( "value-1", "value-2", "value-3", "value-4" );
			assertThat( statementInspector.getSqlQueries() ).filteredOn( sql -> sql.contains( " from DualMapped " ) ).hasSize( 1 );
		} );
	}

	@Test
	void testAssociationInId(SessionFactoryScope scope) {
		final var statementInspector = scope.getCollectingStatementInspector();
		statementInspector.clear();
		scope.inTransaction( session -> {
			final var owners = session.createQuery( "from AssociationIdOwner o order by o.id", AssociationIdOwner.class )
					.getResultList();
			assertThat( owners ).extracting( o -> o.associationId.target.id ).containsExactly( 1L, 2L, 3L, 4L );
			assertThat( owners ).extracting( o -> o.associationId.payload )
					.containsExactly( "value-1", "value-2", "value-3", "value-4" );
			assertThat( statementInspector.getSqlQueries() ).filteredOn( sql -> sql.contains( " from AssociationId " ) ).hasSize( 1 );
		} );
	}

	@Test
	void testLazyReferences(SessionFactoryScope scope) {
		scope.inTransaction( session -> {
			final var references = new ArrayList<DualMapped>();
			for ( long id = 1; id <= 4; id++ ) {
				final var key = new DualMapped();
				key.targetId = id;
				key.scopeId = 10L;
				references.add( session.getReference( DualMapped.class, key ) );
			}
			assertThat( references.get( 3 ).getPayload() ).isEqualTo( "value-4" );
			assertThat( references ).allMatch( Hibernate::isInitialized );
			assertThat( references ).extracting( DualMapped::getPayload )
					.containsExactly( "value-1", "value-2", "value-3", "value-4" );
		} );
	}

	@Test
	void testFindLoadsBatch(SessionFactoryScope scope) {
		scope.inTransaction( session -> {
			final var references = new ArrayList<DualMapped>();
			for ( long id = 1; id <= 4; id++ ) {
				final var key = new DualMapped();
				key.targetId = id;
				key.scopeId = 10L;
				references.add( session.getReference( DualMapped.class, key ) );
			}
			final var key = new DualMapped();
			key.targetId = 3L;
			key.scopeId = 10L;
			assertThat( session.find( DualMapped.class, key ).getPayload() ).isEqualTo( "value-3" );
			assertThat( references ).allMatch( Hibernate::isInitialized );
			assertThat( references ).extracting( DualMapped::getPayload )
					.containsExactly( "value-1", "value-2", "value-3", "value-4" );
		} );
	}

	@Entity(name = "Target")
	static class Target {
		@Id
		Long id;
		String name;
	}

	@Entity(name = "DualMapped")
	static class DualMapped {
		@Id
		@Column(name = "TARGET_ID")
		Long targetId;
		@Id
		@Column(name = "SCOPE_ID")
		Long scopeId;
		@ManyToOne(optional = false)
		@Fetch(FetchMode.SELECT)
		@JoinColumn(name = "TARGET_ID", nullable = false, insertable = false, updatable = false)
		Target target;
		String payload;

		String getPayload() {
			return payload;
		}

		@Override
		public boolean equals(Object o) {
			return o instanceof DualMapped other
				&& Objects.equals( targetId, other.targetId )
				&& Objects.equals( scopeId, other.scopeId );
		}

		@Override
		public int hashCode() {
			return Objects.hash( targetId, scopeId );
		}
	}

	@Entity(name = "DualMappedOwner")
	static class DualMappedOwner {
		@Id
		Long id;
		@ManyToOne(optional = false)
		@JoinColumn(name = "TARGET_ID", referencedColumnName = "TARGET_ID")
		@JoinColumn(name = "SCOPE_ID", referencedColumnName = "SCOPE_ID")
		DualMapped dualMapped;
	}

	@Entity(name = "AssociationId")
	static class AssociationId {
		@Id
		@ManyToOne(optional = false)
		@Fetch(FetchMode.SELECT)
		@JoinColumn(name = "TARGET_ID", nullable = false)
		Target target;
		@Id
		@Column(name = "SCOPE_ID")
		Long scopeId;
		String payload;

		@Override
		public boolean equals(Object o) {
			return o instanceof AssociationId other
				&& Objects.equals( target == null ? null : target.id, other.target == null ? null : other.target.id )
				&& Objects.equals( scopeId, other.scopeId );
		}

		@Override
		public int hashCode() {
			return Objects.hash( target == null ? null : target.id, scopeId );
		}
	}

	@Entity(name = "AssociationIdOwner")
	static class AssociationIdOwner {
		@Id
		Long id;
		@ManyToOne(optional = false)
		@JoinColumn(name = "TARGET_ID", referencedColumnName = "TARGET_ID")
		@JoinColumn(name = "SCOPE_ID", referencedColumnName = "SCOPE_ID")
		AssociationId associationId;
	}
}
