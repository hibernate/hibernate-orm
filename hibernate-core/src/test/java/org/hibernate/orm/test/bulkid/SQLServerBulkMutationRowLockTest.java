package org.hibernate.orm.test.bulkid;

import java.util.ArrayList;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.ForeignKey;
import jakarta.persistence.Id;
import jakarta.persistence.MappedSuperclass;
import jakarta.persistence.SecondaryTable;
import jakarta.persistence.Table;

import org.hibernate.dialect.SQLServerDialect;
import org.hibernate.dialect.sql.ast.internal.SQLServerSqlAstTranslator;
import org.hibernate.dialect.sql.ast.spi.MutationKind;
import org.hibernate.dialect.sql.ast.spi.SqlAstTranslationRequest;
import org.hibernate.query.internal.QueryOptionsImpl;
import org.hibernate.spi.NavigablePath;
import org.hibernate.sql.ast.spi.creation.SqlAliasBaseConstant;
import org.hibernate.sql.ast.spi.query.expression.QueryLiteral;
import org.hibernate.sql.ast.spi.query.from.NamedTableReference;
import org.hibernate.sql.ast.spi.query.from.StandardTableGroup;
import org.hibernate.sql.ast.spi.query.from.UnionTableReference;
import org.hibernate.sql.ast.spi.query.select.QuerySpec;
import org.hibernate.sql.ast.spi.query.select.SelectStatement;
import org.hibernate.sql.results.internal.SqlSelectionImpl;
import org.hibernate.testing.orm.junit.DomainModel;
import org.hibernate.testing.orm.junit.Jira;
import org.hibernate.testing.orm.junit.RequiresDialect;
import org.hibernate.testing.orm.junit.SessionFactory;
import org.hibernate.testing.orm.junit.SessionFactoryScope;
import org.hibernate.type.StandardBasicTypes;

import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hibernate.orm.test.locking.ConcurrencyTestSupport.assertWriteProtected;

/// Bulk secondary-table writes retain physical root-row protection with covering indexes.
///
/// @author Steve Ebersole
@RequiresDialect(SQLServerDialect.class)
@DomainModel(annotatedClasses = {
		SQLServerBulkMutationRowLockTest.ClusteredRow.class,
		SQLServerBulkMutationRowLockTest.HeapRow.class
})
@SessionFactory(exportSchema = false, useCollectingStatementObserver = true)
@Jira("https://hibernate.atlassian.net/browse/HHH-20497")
class SQLServerBulkMutationRowLockTest {
	@BeforeAll
	static void createTables(SessionFactoryScope scope) {
		scope.inTransaction( session -> session.doWork( connection -> {
			try ( var statement = connection.createStatement() ) {
				for ( var fixture : Fixture.values() ) {
					statement.execute(
							"create table " + fixture.rootTable()
							+ " (id int not null, lookup_value int not null, revision int not null, primary key "
							+ ( fixture == Fixture.HEAP ? "nonclustered" : "clustered" ) + " (id))"
					);
					statement.execute(
							"create unique nonclustered index " + fixture.table + "_lookup on "
							+ fixture.rootTable() + " (lookup_value) include (id)"
					);
					statement.execute(
							"create table " + fixture.detailTable()
							+ " (id int not null primary key, detail varchar(255), constraint fk_" + fixture.table
							+ " foreign key (id) references "
							+ fixture.rootTable() + " (id))"
					);
					try ( var layout = connection.prepareStatement(
							"select count(*) from sys.indexes where object_id=object_id(?) and index_id=? and type=?"
					) ) {
						layout.setString( 1, fixture.rootTable() );
						layout.setInt( 2, fixture == Fixture.HEAP ? 0 : 1 );
						layout.setInt( 3, fixture == Fixture.HEAP ? 0 : 1 );
						try ( var rows = layout.executeQuery() ) {
							assertThat( rows.next() ).isTrue();
							assertThat( rows.getInt( 1 ) ).as( fixture + " base storage" ).isOne();
						}
					}
					try ( var index = connection.prepareStatement(
							"select c.name from sys.indexes i join sys.index_columns ic"
									+ " on i.object_id=ic.object_id and i.index_id=ic.index_id"
									+ " join sys.columns c on c.object_id=ic.object_id and c.column_id=ic.column_id"
									+ " where i.object_id=object_id(?) and i.name=?"
					) ) {
						index.setString( 1, fixture.rootTable() );
						index.setString( 2, fixture.table + "_lookup" );
						final var columns = new ArrayList<String>();
						try ( var rows = index.executeQuery() ) {
							while ( rows.next() ) {
								columns.add( rows.getString( 1 ) );
							}
						}
						assertThat( columns ).contains( "id", "lookup_value" ).doesNotContain( "revision" );
					}
				}
			}
		} ) );
	}

	@BeforeEach
	void createData(SessionFactoryScope scope) {
		scope.inTransaction( session -> {
			for ( int id = 1; id <= 8; id++ ) {
				session.persist( new ClusteredRow( id ) );
				session.persist( new HeapRow( id ) );
			}
		} );
		scope.getCollectingStatementObserver().clear();
	}

	@AfterEach
	void dropData(SessionFactoryScope scope) {
		scope.dropData();
	}

	@AfterAll
	static void dropTables(SessionFactoryScope scope) {
		scope.inTransaction( session -> session.doWork( connection -> {
			try ( var statement = connection.createStatement() ) {
				for ( var fixture : Fixture.values() ) {
					statement.execute( "drop table if exists " + fixture.detailTable() );
					statement.execute( "drop table if exists " + fixture.rootTable() );
				}
			}
		} ) );
	}

	@ParameterizedTest
	@EnumSource(Fixture.class)
	void retainsRootRowUntilCommit(Fixture fixture, SessionFactoryScope scope) throws Exception {
		verifyProtection( fixture, scope, true );
	}

	@ParameterizedTest
	@EnumSource(Fixture.class)
	void retainsRootRowUntilRollback(Fixture fixture, SessionFactoryScope scope) throws Exception {
		verifyProtection( fixture, scope, false );
	}

	private static void verifyProtection(
			Fixture fixture,
			SessionFactoryScope scope,
			boolean commit
	) throws Exception {
		try ( var owner = scope.getSessionFactory().openSession() ) {
			final var transaction = owner.beginTransaction();
			try {
				final var hql = "update " + fixture.entityName + " set detail='changed' where lookupValue=7";
				assertThat( owner.createMutationQuery( hql ).executeUpdate() ).isOne();
				assertThat( scope.getCollectingStatementObserver().getSqlQueries() )
						.anySatisfy( sql -> assertThat( sql ).contains( fixture.rootTable(), "index(0)" ) );
				assertWriteProtected(
						scope.getSessionFactory(),
						fixture.rootTable(),
						1,
						commit ? transaction::commit : transaction::rollback
				);
			}
			finally {
				if ( transaction.isActive() ) {
					transaction.rollback();
				}
			}
		}
		scope.inTransaction( session -> assertThat( session.createSelectionQuery(
				"select detail, revision from " + fixture.entityName + " where id=1",
				Object[].class
		).getSingleResult() ).containsExactly( commit ? "changed" : "initial", 0 ) );
	}

	@Test
	void mutationContextOnlyAppliesToTheMarkedReference(SessionFactoryScope scope) {
		final var target = tableGroup( scope, new NamedTableReference( Fixture.CLUSTERED.rootTable(), "t" ) );
		final var other = tableGroup( scope, new NamedTableReference( Fixture.HEAP.rootTable(), "other" ) );
		final var query = query( scope, target, MutationKind.UPDATE );
		query.getFromClause().addRoot( other );
		final var sql = translate( scope, query );
		assertThat( sql ).contains( Fixture.CLUSTERED.rootTable() + " t with (updlock,holdlock,rowlock,index(0))" );
		assertThat( sql ).contains( Fixture.HEAP.rootTable() + " other" ).doesNotContain( "other with" );
		assertThat( occurrences( sql ) ).isOne();
	}

	@Test
	void mutationContextAppliesToEveryConcreteUnionMember(SessionFactoryScope scope) {
		final var table = new UnionTableReference(
				"(select id from " + Fixture.CLUSTERED.rootTable() + " union all select id from " + Fixture.HEAP.rootTable() + ")",
				new String[] { Fixture.CLUSTERED.rootTable(), Fixture.HEAP.rootTable() },
				"u"
		);
		final var sql = translate( scope, query( scope, tableGroup( scope, table ), MutationKind.DELETE ) );
		assertThat( sql ).contains(
				Fixture.CLUSTERED.rootTable() + " with (updlock,holdlock,rowlock,index(0))",
				Fixture.HEAP.rootTable() + " with (updlock,holdlock,rowlock,index(0))"
		).doesNotContain( "u with" );
		assertThat( occurrences( sql ) ).isEqualTo( 2 );
	}

	private static int occurrences(String sql) {
		return sql.split( "index\\(0\\)", -1 ).length - 1;
	}

	private static StandardTableGroup tableGroup(SessionFactoryScope scope, NamedTableReference table) {
		final var factory = scope.getSessionFactory();
		final var alias = table.getIdentificationVariable();
		return new StandardTableGroup(
				true,
				new NavigablePath( alias ),
				factory.getMappingMetamodel().getEntityDescriptor( ClusteredRow.class ),
				alias,
				table,
				new SqlAliasBaseConstant( alias ),
				factory
		);
	}

	private static QuerySpec query(SessionFactoryScope scope, StandardTableGroup target, MutationKind kind) {
		final var query = new QuerySpec( true );
		query.getFromClause().addRoot( target );
		query.applyMutationLock( target, kind );
		final var integerType = scope.getSessionFactory().getTypeConfiguration()
				.getBasicTypeRegistry().resolve( StandardBasicTypes.INTEGER );
		query.getSelectClause().addSqlSelection( new SqlSelectionImpl(
				0,
				new QueryLiteral<>( 1, integerType )
		) );
		return query;
	}

	private static String translate(SessionFactoryScope scope, QuerySpec query) {
		final var request = new SqlAstTranslationRequest.Select( scope.getSessionFactory(), new SelectStatement( query ) );
		return new SQLServerSqlAstTranslator<>( request ).translate( null, new QueryOptionsImpl() ).getSqlString();
	}

	enum Fixture {
		CLUSTERED( "ClusteredLockRow", "orm9_bulk_clustered" ),
		HEAP( "HeapLockRow", "orm9_bulk_heap" );

		final String entityName;
		final String table;

		Fixture(String entityName, String table) {
			this.entityName = entityName;
			this.table = table;
		}

		String rootTable() {
			return "dbo.[" + table + "]";
		}

		String detailTable() {
			return "dbo.[" + table + "_detail]";
		}
	}

	@MappedSuperclass
	static abstract class Row {
		@Id
		Integer id;
		@Column(name = "lookup_value")
		int lookupValue;
		int revision;

		Row() {
		}

		Row(int id) {
			this.id = id;
			lookupValue = id == 1 ? 7 : id + 100;
		}
	}

	@Entity(name = "ClusteredLockRow")
	@Table(name = "`orm9_bulk_clustered`", schema = "dbo")
	@SecondaryTable(name = "orm9_bulk_clustered_detail", schema = "dbo", foreignKey = @ForeignKey(name = "fk_orm9_bulk_clustered"))
	static class ClusteredRow extends Row {
		@Column(table = "orm9_bulk_clustered_detail")
		String detail = "initial";

		ClusteredRow() {
		}

		ClusteredRow(int id) {
			super( id );
		}
	}

	@Entity(name = "HeapLockRow")
	@Table(name = "`orm9_bulk_heap`", schema = "dbo")
	@SecondaryTable(name = "orm9_bulk_heap_detail", schema = "dbo", foreignKey = @ForeignKey(name = "fk_orm9_bulk_heap"))
	static class HeapRow extends Row {
		@Column(table = "orm9_bulk_heap_detail")
		String detail = "initial";

		HeapRow() {
		}

		HeapRow(int id) {
			super( id );
		}
	}
}
