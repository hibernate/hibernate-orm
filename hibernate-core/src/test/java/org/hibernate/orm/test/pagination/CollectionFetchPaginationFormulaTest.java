package org.hibernate.orm.test.pagination;

import java.util.ArrayList;
import java.util.List;

import jakarta.persistence.CascadeType;
import jakarta.persistence.Entity;
import jakarta.persistence.FetchType;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.OneToMany;
import jakarta.persistence.Table;

import org.hibernate.Hibernate;
import org.hibernate.annotations.Formula;
import org.hibernate.cfg.QuerySettings;
import org.hibernate.testing.jdbc.CollectingStatementObserver;
import org.hibernate.testing.orm.junit.DialectFeatureChecks;
import org.hibernate.testing.orm.junit.DomainModel;
import org.hibernate.testing.orm.junit.Jira;
import org.hibernate.testing.orm.junit.RequiresDialectFeature;
import org.hibernate.testing.orm.junit.ServiceRegistry;
import org.hibernate.testing.orm.junit.SessionFactory;
import org.hibernate.testing.orm.junit.SessionFactoryScope;
import org.hibernate.testing.orm.junit.Setting;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * @author Ahmed El amraouiyine
 */
@DomainModel(annotatedClasses = {
		CollectionFetchPaginationFormulaTest.PurchaseOrder.class,
		CollectionFetchPaginationFormulaTest.PurchaseOrderItem.class,
		CollectionFetchPaginationFormulaTest.Customer.class,
		CollectionFetchPaginationFormulaTest.Account.class
})
@ServiceRegistry(settings = @Setting(
		name = QuerySettings.FAIL_ON_PAGINATION_OVER_COLLECTION_FETCH,
		value = "true"
))
@SessionFactory(useCollectingStatementObserver = true)
@RequiresDialectFeature(feature = DialectFeatureChecks.SupportsOffsetInSubquery.class)
public class CollectionFetchPaginationFormulaTest {

	@BeforeEach
	void setUp(SessionFactoryScope scope) {
		scope.inTransaction( session -> {
			for ( long i = 1; i <= 3; i++ ) {
				var account = new Account();
				account.id = i;
				account.balance = (int) i * 10;
				session.persist( account );
				var customer = new Customer();
				customer.id = i;
				customer.account = account;
				session.persist( customer );
				final PurchaseOrder order = new PurchaseOrder( i );
				order.customer = customer;
				order.addItem( new PurchaseOrderItem( i * 10 + 1 ) );
				order.addItem( new PurchaseOrderItem( i * 10 + 2 ) );
				session.persist( order );
			}
		} );
	}

	@AfterEach
	void tearDown(SessionFactoryScope scope) {
		scope.getSessionFactory().getSchemaManager().truncate();
	}

	@Test
	void formulaSelectableUsesSafeAliasInPaginatedCollectionFetch(SessionFactoryScope scope) {
		final CollectingStatementObserver sql = scope.getCollectingStatementObserver();
		scope.inTransaction( session -> {
			sql.clear();

			final List<PurchaseOrder> orders = session.createSelectionQuery(
					"from PurchaseOrder o left join fetch o.items order by o.id",
					PurchaseOrder.class
			).setMaxResults( 2 ).list();

			assertEquals( 2, orders.size() );
			assertEquals( 2, orders.get( 0 ).getItemCount() );
			assertEquals( 2, orders.get( 0 ).getItems().size() );
			assertEquals( 2, orders.get( 1 ).getItemCount() );
			assertEquals( 2, orders.get( 1 ).getItems().size() );

			final String generated = sql.getSqlQueries().get( 0 ).toLowerCase();
			assertTrue( generated.contains( "from (select" ) );
			assertFalse( generated.contains( "{@}" ) );
		} );
	}

	@ParameterizedTest
	@ValueSource(ints = { 0, 1 })
	@Jira("https://hibernate.atlassian.net/browse/HHH-20789")
	void formulaTwoToOneJoinsAway(int first, SessionFactoryScope scope) {
		scope.inTransaction( session -> {
			var sql = scope.getCollectingStatementObserver();
			sql.clear();
			var orders = session.createSelectionQuery(
					"select o from PurchaseOrder o left join fetch o.items"
							+ " join fetch o.customer c join fetch c.account order by o.id",
					PurchaseOrder.class
			)
					.setFirstResult( first )
					.setMaxResults( 2 )
					.getResultList();

			assertEquals( 2, orders.size() );
			for ( int i = 0; i < orders.size(); i++ ) {
				var order = orders.get( i );
				assertEquals( first + i + 1L, order.id );
				assertTrue( Hibernate.isInitialized( order.items ) );
				assertEquals( 2, order.items.size() );
				assertTrue( Hibernate.isInitialized( order.customer ) );
				assertTrue( Hibernate.isInitialized( order.customer.account ) );
				assertEquals( ( first + i + 1 ) * 10 + 1, order.customer.account.adjustedBalance );
			}
			assertEquals( 1, sql.getSqlQueries().size() );
			assertTrue( sql.getSqlQueries().get( 0 ).toLowerCase().contains( "from (select" ) );
		} );
	}

	@Entity(name = "PurchaseOrder")
	@Table(name = "purchase_order")
	public static class PurchaseOrder {
		@Id
		private Long id;

		@ManyToOne(fetch = FetchType.LAZY, optional = false)
		@JoinColumn(name = "customer_id", nullable = false)
		private Customer customer;

		@Formula("(select count(i.id) from purchase_order_item i where i.order_id = id)")
		private int itemCount;

		@OneToMany(mappedBy = "order", cascade = CascadeType.ALL)
		private List<PurchaseOrderItem> items = new ArrayList<>();

		public PurchaseOrder() {
		}

		public PurchaseOrder(Long id) {
			this.id = id;
		}

		public Long getId() {
			return id;
		}

		public int getItemCount() {
			return itemCount;
		}

		public List<PurchaseOrderItem> getItems() {
			return items;
		}

		public void addItem(PurchaseOrderItem item) {
			items.add( item );
			item.setOrder( this );
		}
	}

	@Entity(name = "Customer")
	@Table(name = "order_customer")
	public static class Customer {
		@Id
		private Long id;

		@ManyToOne(fetch = FetchType.LAZY, optional = false)
		@JoinColumn(name = "account_id", nullable = false)
		private Account account;
	}

	@Entity(name = "Account")
	@Table(name = "customer_account")
	public static class Account {
		@Id
		private Long id;

		private int balance;

		@Formula("balance + 1")
		private int adjustedBalance;
	}

	@Entity(name = "PurchaseOrderItem")
	@Table(name = "purchase_order_item")
	public static class PurchaseOrderItem {
		@Id
		private Long id;

		@ManyToOne(fetch = FetchType.LAZY)
		@JoinColumn(name = "order_id")
		private PurchaseOrder order;

		public PurchaseOrderItem() {
		}

		public PurchaseOrderItem(Long id) {
			this.id = id;
		}

		public Long getId() {
			return id;
		}

		public PurchaseOrder getOrder() {
			return order;
		}

		public void setOrder(PurchaseOrder order) {
			this.order = order;
		}
	}
}
