package org.hibernate.temporal.audit;

import java.util.List;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.SecondaryTable;

import org.hibernate.annotations.Audited;
import org.hibernate.annotations.SecondaryRow;
import org.hibernate.audit.AuditEntry;
import org.hibernate.audit.AuditLogFactory;
import org.hibernate.dialect.HSQLDialect;
import org.hibernate.testing.orm.junit.AuditedTest;
import org.hibernate.testing.orm.junit.DomainModel;
import org.hibernate.testing.orm.junit.Jira;
import org.hibernate.testing.orm.junit.RequiresDialect;
import org.hibernate.testing.orm.junit.SessionFactory;
import org.hibernate.testing.orm.junit.SessionFactoryScope;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hibernate.audit.ModificationType.ADD;
import static org.hibernate.audit.ModificationType.MOD;
import static org.hibernate.orm.test.bulkid.MutationConcurrencyTestSupport.assertAfterWaiting;
import static org.hibernate.orm.test.bulkid.MutationConcurrencyTestSupport.assumeHsqlTableLocks;
import static org.junit.jupiter.api.Assertions.assertEquals;

@AuditedTest
@SessionFactory(useCollectingStatementObserver = true)
@DomainModel(annotatedClasses = { AuditMutationLogTest.Item.class, AuditMutationLogTest.Product.class })
class AuditMutationLogTest {
	@Audited
	@Entity(name = "LogItem")
	static class Item {
		@Id
		@Column(name = "hib_change")
		int id;
		int quantity;
	}

	@Audited
	@Entity(name = "LogProduct")
	@SecondaryTable(name = "ProductDetails")
	@SecondaryRow(table = "ProductDetails", optional = false)
	static class Product {
		@Id
		int id;
		int quantity;
		@Audited.Excluded
		String note;
		@Audited.Excluded
		@Column(table = "ProductDetails")
		String details;
	}

	@AfterEach
	void cleanUp(SessionFactoryScope scope) {
		scope.dropData();
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21509")
	void completionSqlIsIndependentOfStatementCount(SessionFactoryScope scope) {
		scope.inTransaction( session -> session.persist( new Item() ) );
		final var shortTransaction = completionSql( scope, 1, 1 );
		final var longTransaction = completionSql( scope, 2, 32 );
		assertThat( longTransaction ).isNotEmpty().isEqualTo( shortTransaction );
		try (var log = AuditLogFactory.create( scope.getSessionFactory() )) {
			assertThat( log.getHistory( Item.class, 0 ) )
					.extracting( AuditEntry::modificationType )
					.containsExactly( ADD, MOD, MOD );
			assertThat( log.getHistory( Item.class, 33 ) )
					.extracting( AuditEntry::modificationType )
					.containsExactly( ADD );
		}
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21509")
	void excludedStagedUpdatesUseNormalLogCleanup(SessionFactoryScope scope) {
		scope.inTransaction( session -> {
			final var product = new Product();
			product.id = 1;
			session.persist( product );
			session.persist( new Product() );
		} );
		final var observer = scope.getCollectingStatementObserver();
		scope.inTransaction( session -> {
			observer.clear();
			final var update = session.createMutationQuery(
					"update LogProduct set note = :note, details = :note where id = 1"
			);
			assertEquals( 1, update.setParameter( "note", "first" ).executeUpdate() );
			assertEquals( 1, update.setParameter( "note", "second" ).executeUpdate() );
			observer.assertQueries().noneMatch( sql -> sql.startsWith( "delete " ) );
			session.createMutationQuery( "update LogProduct set quantity = 1 where id = 0" ).executeUpdate();
		} );
		try (var log = AuditLogFactory.create( scope.getSessionFactory() )) {
			assertThat( log.getHistory( Product.class, 0 ) )
					.extracting( AuditEntry::modificationType )
					.containsExactly( ADD, MOD );
			assertThat( log.getHistory( Product.class, 1 ) )
					.extracting( AuditEntry::modificationType )
					.containsExactly( ADD );
		}
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21514")
	@RequiresDialect(HSQLDialect.class)
	void lockSecondaryTableWhenStagingInTheLog(SessionFactoryScope scope) throws Exception {
		assumeHsqlTableLocks( scope );
		scope.inTransaction( session -> {
			final var product = new Product();
			product.id = 1;
			product.details = "available";
			session.persist( product );
		} );
		assertAfterWaiting(
				scope,
				session -> session.createMutationQuery(
						"update LogProduct set quantity = 2 where details = :details"
				).setParameter( "details", "available" ).executeUpdate(),
				session -> session.createNativeMutationQuery(
						"update ProductDetails set details = 'unavailable' where id = 1"
				).executeUpdate(),
				1
		);
		try (var log = AuditLogFactory.create( scope.getSessionFactory() )) {
			assertThat( log.getHistory( Product.class, 1 ) )
					.extracting( AuditEntry::modificationType )
					.containsExactly( ADD, MOD );
		}
	}

	private static List<String> completionSql(SessionFactoryScope scope, int first, int count) {
		final var observer = scope.getCollectingStatementObserver();
		scope.inTransaction( session -> {
			final var insert = session.createMutationQuery( "insert into LogItem (id, quantity) values (:id, 0)" );
			for ( int i = 0; i < count; i++ ) {
				assertEquals( 1, insert.setParameter( "id", first + i ).executeUpdate() );
			}
			session.createMutationQuery( "update LogItem set quantity = quantity + 1" ).executeUpdate();
			observer.clear();
		} );
		return observer.getSqlQueries();
	}
}
