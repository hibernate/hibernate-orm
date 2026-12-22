package org.hibernate.temporal.audit;

import java.util.Locale;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;

import org.hibernate.annotations.Audited;
import org.hibernate.annotations.TenantId;
import org.hibernate.temporal.audit.EntityTrackingChangesetListenerTest.EntityChange;
import org.hibernate.temporal.audit.EntityTrackingChangesetListenerTest.TrackingListener;
import org.hibernate.temporal.audit.EntityTrackingChangesetListenerTest.TrackingRevisionInfo;
import org.hibernate.testing.orm.junit.AfterClassTemplate;
import org.hibernate.testing.orm.junit.AuditedTest;
import org.hibernate.testing.orm.junit.DomainModel;
import org.hibernate.testing.orm.junit.Jira;
import org.hibernate.testing.orm.junit.ServiceRegistry;
import org.hibernate.testing.orm.junit.SessionFactory;
import org.hibernate.testing.orm.junit.SessionFactoryScope;
import org.hibernate.testing.orm.junit.Setting;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hibernate.cfg.MultiTenancySettings.MULTI_TENANT_RLS_ENABLED;

@AuditedTest
@DomainModel(annotatedClasses = {EntityTrackingChangesetListenerTenantTest.TenantItem.class, TrackingRevisionInfo.class})
@ServiceRegistry(settings = @Setting(name = MULTI_TENANT_RLS_ENABLED, value = "false"))
@SessionFactory(useCollectingStatementObserver = true)
class EntityTrackingChangesetListenerTenantTest {
	@AfterClassTemplate
	void cleanup(SessionFactoryScope scope) {
		TrackingListener.changes.clear();
		scope.getSessionFactory().getSchemaManager().truncate();
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21509")
	void bulkCallbacksRespectTenantIsolation(SessionFactoryScope scope) {
		try ( var session = scope.getSessionFactory().withOptions().tenantIdentifier( "mine" ).openSession() ) {
			scope.inTransaction( session, s -> s.persist( new TenantItem() ) );
			TrackingListener.changes.clear();
			final var observer = scope.getCollectingStatementObserver();
			observer.clear();
			scope.inTransaction( session, s -> s.createMutationQuery( "delete from TenantItem" ).executeUpdate() );
			assertThat( TrackingListener.changes ).extracting( EntityChange::entityId ).containsExactly( 704L );
			observer.assertQueries()
					.map( sql -> sql.toLowerCase( Locale.ROOT ) )
					.filteredOn( sql -> sql.startsWith( "select" ) && sql.contains( "tenant_item_hist" ) )
					.singleElement().asString().contains( "tenant_id" );
		}
	}

	@Audited
	@Audited.Table(name = "tenant_item_hist")
	@Entity(name = "TenantItem")
	static class TenantItem {
		@Id long id = 704;
		@TenantId @Column(name = "tenant_id") String tenant;
	}
}
