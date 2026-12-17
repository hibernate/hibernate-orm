package org.hibernate.orm.test.multitenancy.rowsecurity;

import java.util.List;
import java.util.function.Consumer;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.MappedSuperclass;
import jakarta.persistence.Table;

import org.hibernate.Session;
import org.hibernate.SharedSessionContract;
import org.hibernate.annotations.Audited;
import org.hibernate.annotations.Temporal;
import org.hibernate.annotations.TenantId;
import org.hibernate.context.spi.CurrentTenantIdentifierResolver;
import org.hibernate.dialect.PostgreSQLDialect;
import org.hibernate.temporal.spi.ChangesetIdentifierSupplier;
import org.hibernate.testing.orm.junit.DialectFeatureChecks;
import org.hibernate.testing.orm.junit.DomainModel;
import org.hibernate.testing.orm.junit.Jira;
import org.hibernate.testing.orm.junit.RequiresDialect;
import org.hibernate.testing.orm.junit.RequiresDialectFeature;
import org.hibernate.testing.orm.junit.ServiceRegistry;
import org.hibernate.testing.orm.junit.SessionFactory;
import org.hibernate.testing.orm.junit.SessionFactoryScope;
import org.hibernate.testing.orm.junit.Setting;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.hibernate.cfg.MultiTenancySettings.MULTI_TENANT_IDENTIFIER_RESOLVER;
import static org.hibernate.cfg.StateManagementSettings.AUDIT_STRATEGY;
import static org.hibernate.cfg.StateManagementSettings.CHANGESET_ID_SUPPLIER;
import static org.hibernate.cfg.StateManagementSettings.TEMPORAL_TABLE_STRATEGY;

/// The history table and the audit log table of an entity with a tenant id
/// hold copies of its rows, and are protected by row-level security just as
/// the table holding its current data is.
@DomainModel(annotatedClasses = {
		RowLevelSecurityAuxiliaryTableTest.TemporalDocument.class,
		RowLevelSecurityAuxiliaryTableTest.AuditedDocument.class
})
@SessionFactory
@ServiceRegistry(settings = {
		@Setting(name = MULTI_TENANT_IDENTIFIER_RESOLVER,
				value = "org.hibernate.orm.test.multitenancy.rowsecurity.RowLevelSecurityAuxiliaryTableTest$TenantResolver"),
		@Setting(name = TEMPORAL_TABLE_STRATEGY, value = "HISTORY_TABLE"),
		@Setting(name = AUDIT_STRATEGY, value = "VALIDITY"),
		@Setting(name = CHANGESET_ID_SUPPLIER,
				value = "org.hibernate.orm.test.multitenancy.rowsecurity.RowLevelSecurityAuxiliaryTableTest$Changesets")
})
// the test reads the PostgreSQL catalog and switches role with PostgreSQL syntax
@RequiresDialect(PostgreSQLDialect.class)
// a dialect which extends PostgreSQLDialect need not have row-level security
@RequiresDialectFeature(feature = DialectFeatureChecks.RowLevelSecurity.class)
@Jira("https://hibernate.atlassian.net/browse/HHH-21366")
class RowLevelSecurityAuxiliaryTableTest {
	private static final String RLS_TEST_ROLE = "hibernate_rls_auxiliary_test";
	private static final List<String> TABLES = List.of(
			"rls_temporal_document", "rls_temporal_document_history",
			"rls_audited_document", "rls_audited_document_aud"
	);

	private static final String TENANT_ONE = "tenant-one";
	private static final String TENANT_TWO = "tenant-two";
	private static final String ROOT_TENANT = "root-tenant";

	static String currentTenant;
	static int currentChangeset;

	public static class TenantResolver implements CurrentTenantIdentifierResolver<String> {
		@Override
		public String resolveCurrentTenantIdentifier() {
			return currentTenant;
		}

		@Override
		public boolean validateExistingCurrentSessions() {
			return false;
		}

		@Override
		public boolean isRoot(String tenantId) {
			return ROOT_TENANT.equals( tenantId );
		}
	}

	public static class Changesets implements ChangesetIdentifierSupplier<Integer> {
		@Override
		public Integer generateIdentifier(SharedSessionContract session) {
			return ++currentChangeset;
		}
	}

	@AfterEach
	void cleanup(SessionFactoryScope scope) {
		currentTenant = ROOT_TENANT;
		scope.inTransaction( session -> {
			for ( String table : TABLES ) {
				session.createNativeMutationQuery( "delete from " + table ).executeUpdate();
			}
		} );
	}

	@Test
	void historyTableIsProtected(SessionFactoryScope scope) {
		assertProtected( scope, "rls_temporal_document_history", 1L, 2L,
				session -> session.persist( new TemporalDocument( id( session ), "original" ) ),
				session -> session.find( TemporalDocument.class, id( session ) ).title = "changed",
				session -> session.remove( session.find( TemporalDocument.class, id( session ) ) ) );
	}

	@Test
	void auditTableIsProtected(SessionFactoryScope scope) {
		assertProtected( scope, "rls_audited_document_aud", 1L, 2L,
				session -> session.persist( new AuditedDocument( id( session ), "original" ) ),
				session -> session.find( AuditedDocument.class, id( session ) ).title = "changed",
				session -> session.remove( session.find( AuditedDocument.class, id( session ) ) ) );
	}

	/// Each tenant has a document whose identifier is given by its tenant.
	private static Long id(Session session) {
		return TENANT_ONE.equals( session.getTenantIdentifier() ) ? 1L : 2L;
	}

	private void assertProtected(
			SessionFactoryScope scope, String auxiliaryTable, Long tenantOneId, Long tenantTwoId,
			Consumer<Session> persist, Consumer<Session> update, Consumer<Session> remove) {
		prepareRole( scope, auxiliaryTable );

		// each tenant writes two rows of the auxiliary table, and updates the first of them
		for ( String tenant : List.of( TENANT_ONE, TENANT_TWO ) ) {
			currentTenant = tenant;
			inRlsTransaction( scope, persist );
			inRlsTransaction( scope, update );
		}

		currentTenant = TENANT_ONE;
		inRlsTransaction( scope, session -> assertThat( auxiliaryRowIds( session, auxiliaryTable ) )
				.containsExactly( tenantOneId, tenantOneId ) );
		currentTenant = TENANT_TWO;
		inRlsTransaction( scope, session -> assertThat( auxiliaryRowIds( session, auxiliaryTable ) )
				.containsExactly( tenantTwoId, tenantTwoId ) );
		currentTenant = ROOT_TENANT;
		inRlsTransaction( scope, session -> assertThat( auxiliaryRowIds( session, auxiliaryTable ) )
				.containsExactly( tenantOneId, tenantOneId, tenantTwoId, tenantTwoId ) );

		// a tenant cannot give another tenant a row of the auxiliary table
		currentTenant = TENANT_ONE;
		assertThatThrownBy( () -> inRlsTransaction( scope, session ->
				session.createNativeMutationQuery( "update " + auxiliaryTable + " set tenant_id = :tenant" )
						.setParameter( "tenant", TENANT_TWO )
						.executeUpdate() ) )
				.isInstanceOf( RuntimeException.class );

		// the rows which record a removal are written under the same policy
		currentTenant = TENANT_ONE;
		inRlsTransaction( scope, remove );
		currentTenant = TENANT_TWO;
		inRlsTransaction( scope, session -> assertThat( auxiliaryRowIds( session, auxiliaryTable ) )
				.containsExactly( tenantTwoId, tenantTwoId ) );
	}

	private static List<Long> auxiliaryRowIds(Session session, String auxiliaryTable) {
		return session.createNativeQuery( "select id from " + auxiliaryTable + " order by id", Long.class )
				.getResultList();
	}

	private void inRlsTransaction(SessionFactoryScope scope, Consumer<Session> action) {
		scope.inTransaction( session -> {
			// a superuser bypasses row-level security
			session.doWork( connection -> {
				try ( var statement = connection.createStatement() ) {
					statement.execute( "set local role " + RLS_TEST_ROLE );
				}
			} );
			action.accept( session );
		} );
	}

	private void prepareRole(SessionFactoryScope scope, String auxiliaryTable) {
		currentTenant = ROOT_TENANT;
		scope.inTransaction( session -> {
			assertThat( session.createNativeQuery(
					"select relrowsecurity and relforcerowsecurity from pg_class where oid = '"
							+ auxiliaryTable + "'::regclass",
					Boolean.class
			).getSingleResult() ).isTrue();
			session.doWork( connection -> {
				try ( var statement = connection.createStatement() ) {
					statement.execute( "do $$ begin create role " + RLS_TEST_ROLE
							+ "; exception when duplicate_object then null; end $$" );
					statement.execute( "alter role " + RLS_TEST_ROLE + " nosuperuser nobypassrls" );
					statement.execute( "grant usage on schema public to " + RLS_TEST_ROLE );
					for ( String table : TABLES ) {
						statement.execute( "grant select, insert, update, delete on table " + table
								+ " to " + RLS_TEST_ROLE );
					}
				}
			} );
		} );
	}

	@MappedSuperclass
	static class Document {
		@Id
		Long id;

		@TenantId
		@Column(name = "tenant_id", nullable = false)
		String tenantId;

		String title;

		Document() {
		}

		Document(Long id, String title) {
			this.id = id;
			this.title = title;
		}
	}

	@Entity(name = "RlsTemporalDocument")
	@Table(name = "rls_temporal_document")
	@Temporal
	static class TemporalDocument extends Document {
		TemporalDocument() {
		}

		TemporalDocument(Long id, String title) {
			super( id, title );
		}
	}

	@Entity(name = "RlsAuditedDocument")
	@Table(name = "rls_audited_document")
	@Audited
	static class AuditedDocument extends Document {
		AuditedDocument() {
		}

		AuditedDocument(Long id, String title) {
			super( id, title );
		}
	}
}
