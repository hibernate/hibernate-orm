/*
 * SPDX-License-Identifier: Apache-2.0
 * Copyright Red Hat Inc. and Hibernate Authors
 */
package org.hibernate.orm.test.pagination;

import java.util.ArrayList;
import java.util.List;

import jakarta.persistence.CascadeType;
import jakarta.persistence.Column;
import jakarta.persistence.DiscriminatorValue;
import jakarta.persistence.Entity;
import jakarta.persistence.FetchType;
import jakarta.persistence.Id;
import jakarta.persistence.Inheritance;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.OneToMany;
import jakarta.persistence.Table;

import org.hibernate.Hibernate;
import org.hibernate.annotations.DiscriminatorFormula;
import org.hibernate.annotations.Formula;
import org.hibernate.cfg.QuerySettings;
import org.hibernate.testing.jdbc.SQLStatementInspector;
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

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * @author Ahmed El amraouiyine
 */
@DomainModel(annotatedClasses = {
		CollectionFetchPaginationFormulaTest.PurchaseOrder.class,
		CollectionFetchPaginationFormulaTest.PurchaseOrderItem.class,
		CollectionFetchPaginationFormulaTest.Supplier.class,
		CollectionFetchPaginationFormulaTest.PreferredSupplier.class
})
@ServiceRegistry(settings = @Setting(
		name = QuerySettings.FAIL_ON_PAGINATION_OVER_COLLECTION_FETCH,
		value = "true"
))
@SessionFactory(useCollectingStatementInspector = true)
@RequiresDialectFeature(feature = DialectFeatureChecks.SupportsOffsetInSubquery.class)
public class CollectionFetchPaginationFormulaTest {

	@BeforeEach
	void setUp(SessionFactoryScope scope) {
		scope.inTransaction( session -> {
			for ( long i = 1; i <= 3; i++ ) {
				final Supplier supplier = i == 2 ? new PreferredSupplier() : new Supplier();
				supplier.id = i;
				supplier.rating = (int) i;
				session.persist( supplier );
				final PurchaseOrder order = new PurchaseOrder( i );
				order.supplier = supplier;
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
		final SQLStatementInspector sql = scope.getCollectingStatementInspector();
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

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-20789")
	void joinedFormulasUseSafeAliasesInPaginatedCollectionFetch(SessionFactoryScope scope) {
		final var sql = scope.getCollectingStatementInspector();
		scope.inTransaction( session -> {
			sql.clear();
			final var orders = session.createSelectionQuery(
					"""
					from PurchaseOrder o
					left join fetch o.items
					join fetch o.supplier s
					order by s.adjustedRating desc, o.id
					""",
					PurchaseOrder.class
			).setFirstResult( 1 ).setMaxResults( 1 ).list();

			assertEquals( 1, orders.size() );
			final var order = orders.get( 0 );
			assertEquals( 2L, order.getId() );
			assertTrue( Hibernate.isInitialized( order.getItems() ) );
			assertEquals( List.of( 21L, 22L ), order.getItems().stream().map( PurchaseOrderItem::getId ).sorted().toList() );
			final var supplier = order.supplier;
			assertTrue( Hibernate.isInitialized( supplier ) );
			assertInstanceOf( PreferredSupplier.class, supplier );
			assertEquals( 2, supplier.rating );
			assertEquals( 12, supplier.adjustedRating );
			assertEquals( 102, supplier.displayRating );
			assertEquals( 1, sql.getSqlQueries().size() );
			assertTrue( sql.getSqlQueries().get( 0 ).toLowerCase().contains( "from (select" ) );
		} );
	}

	@Entity(name = "PurchaseOrder")
	@Table(name = "purchase_order")
	public static class PurchaseOrder {
		@Id
		private Long id;

		@Formula("(select count(i.id) from purchase_order_item i where i.order_id = id)")
		private int itemCount;

		@ManyToOne(fetch = FetchType.LAZY, optional = false)
		private Supplier supplier;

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

	@Entity(name = "Supplier")
	@Inheritance
	@DiscriminatorValue("regular")
	@DiscriminatorFormula("case when FORMULA = 2 then 'preferred' else 'regular' end")
	public static class Supplier {
		@Id
		private Long id;

		@Column(name = "FORMULA")
		private int rating;

		@Formula("FORMULA + 10")
		private int adjustedRating;

		@Formula("FORMULA + 100")
		private int displayRating;
	}

	@Entity(name = "PreferredSupplier")
	@DiscriminatorValue("preferred")
	public static class PreferredSupplier extends Supplier {
	}
}
