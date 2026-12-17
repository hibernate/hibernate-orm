package org.hibernate.orm.test.rowid;

import java.util.List;
import java.util.regex.Pattern;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

import org.hibernate.annotations.RowId;
import org.hibernate.dialect.Dialect;

import org.hibernate.testing.jdbc.CollectingStatementObserver;
import org.hibernate.testing.orm.junit.DialectFeatureCheck;
import org.hibernate.testing.orm.junit.DomainModel;
import org.hibernate.testing.orm.junit.Jira;
import org.hibernate.testing.orm.junit.RequiresDialectFeature;
import org.hibernate.testing.orm.junit.SessionFactory;
import org.hibernate.testing.orm.junit.SessionFactoryScope;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.NullSource;
import org.junit.jupiter.params.provider.ValueSource;

import static org.hamcrest.CoreMatchers.is;
import static org.hamcrest.CoreMatchers.not;
import static org.hibernate.dialect.generated.spi.GeneratedValuesSupport.Capability.INSERT_RETURNING_ROW_ID;
import static org.hibernate.testing.hamcrest.CollectionMatchers.hasSize;
import static org.junit.Assert.assertThat;
import static org.junit.jupiter.api.Assertions.assertNotNull;

/**
 * @author Nathan Xu
 */
@DomainModel( annotatedClasses = RowIdTest.Product.class )
@SessionFactory(useCollectingStatementObserver = true)
public class RowIdTest {

	@BeforeEach
	void setUp(SessionFactoryScope scope) {
		scope.inTransaction( session -> {
			Product product = new Product();
			product.setId( "1L" );
			product.setName( "Mobile phone" );
			product.setNumber( "123-456-7890" );
			session.persist( product );
		} );
	}

	@AfterEach
	void cleanup(SessionFactoryScope scope) {
		scope.dropData();
	}

	@ParameterizedTest
	@NullSource
	@ValueSource(ints = { 0, 5 })
	@RequiresDialectFeature(feature = SupportsInsertReturningRowId.class)
	@Jira("https://hibernate.atlassian.net/browse/HHH-20294")
	void testInsertReturningRowId(Integer batchSize, SessionFactoryScope scope) {
		scope.inTransaction( session -> {
			session.setJdbcBatchSize( batchSize );
			var product = new Product();
			product.setId( "2L" );
			product.setName( "Original" );
			session.persist( product );
			session.flush();

			var entry = session.getPersistenceContextInternal().getEntry( product );
			assertNotNull( entry.getRowId() );
			scope.getCollectingStatementObserver().clear();
			product.setName( "Updated" );
			session.flush();
			var statements = scope.getCollectingStatementObserver().getSqlQueries();
			assertThat( statements, hasSize( 1 ) );
			var rowId = session.getJdbcServices().getDialect().getRowIdSupport().resolveExpression( "" );
			assertThat(
					statements.get( 0 ).matches( "(?i).*\\bwhere\\s+" + Pattern.quote( rowId ) + "\\s*=.*" ),
					is( true )
			);
		} );
		scope.inTransaction( session ->
				assertThat( session.find( Product.class, "2L" ).getName(), is( "Updated" ) ) );
	}

	@Test
	void testRowId(SessionFactoryScope scope) {
		final String updatedName = "Smart phone";
		scope.inTransaction( session -> {
			final var rowIdSupport = scope.getSessionFactory().getJdbcServices().getDialect().getRowIdSupport();
			String rowId = rowIdSupport.resolveExpression( "" );

			CollectingStatementObserver statementInspector = scope.getCollectingStatementObserver();
			statementInspector.clear();

			Product product = session.find( Product.class, "1L" );

			List<String> sqls = statementInspector.getSqlQueries();

			assertThat( sqls, hasSize( 1 ) );
			assertThat( rowId == null
					|| sqls.get(0).matches( "(?i).*\\bselect\\b.+\\." + rowId + ".*\\bfrom\\s+product\\b.*" ),
					is( true ) );

			assertThat( product.getName(), not( is( updatedName ) ) );

			product.setName( updatedName );

			statementInspector.clear();
			session.flush();

			sqls = statementInspector.getSqlQueries();

			assertThat( sqls, hasSize( 1 ) );
			assertThat(  rowId == null
					|| sqls.get( 0 ).matches( "(?i).*\\bupdate\\s+product\\b.+?\\bwhere\\s+" + rowId + "\\s*=.*" ),
					is( true ) );

			product.setNumber( "987-654-3210" );
			statementInspector.clear();
			session.flush();
			sqls = statementInspector.getSqlQueries();
			assertThat( sqls, hasSize( 1 ) );
			if ( rowId != null ) {
				assertThat( sqls.get( 0 ).matches( "(?i).*\\bwhere\\s+" + rowId + "\\s*=.*" ),
						is( rowIdSupport.isStableAcrossUpdates() ) );
			}
		} );

		scope.inTransaction( session -> {
			Product product = session.createQuery( "from Product", Product.class ).uniqueResult();
			assertThat( product.getName(), is( updatedName ) );
		} );
	}

	public static class SupportsInsertReturningRowId implements DialectFeatureCheck {
		@Override
		public boolean apply(Dialect dialect) {
			return dialect.getRowIdSupport().isSupported()
					&& dialect.getGeneratedValuesSupport().supports( INSERT_RETURNING_ROW_ID );
		}
	}

	@Entity(name = "Product")
	@Table(name = "product")
	@RowId
	public static class Product {

		@Id
		private String id;

		@Column(name = "`name`")
		private String name;

		@Column(name = "`number`")
		private String number;

		public String getId() {
			return id;
		}

		public void setId(String id) {
			this.id = id;
		}

		public String getName() {
			return name;
		}

		public void setName(String name) {
			this.name = name;
		}

		public String getNumber() {
			return number;
		}

		public void setNumber(String number) {
			this.number = number;
		}

	}
}
