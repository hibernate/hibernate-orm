package org.hibernate.community.dialect;

import jakarta.persistence.Entity;
import jakarta.persistence.Id;

import org.hibernate.boot.MetadataSources;
import org.hibernate.boot.registry.StandardServiceRegistryBuilder;
import org.hibernate.cfg.AvailableSettings;
import org.hibernate.boot.model.naming.Identifier;
import org.hibernate.boot.model.relational.QualifiedName;
import org.hibernate.boot.model.relational.QualifiedSequenceName;
import org.hibernate.boot.model.relational.QualifiedTableName;
import org.hibernate.boot.model.relational.SqlStringGenerationContext;
import org.hibernate.dialect.Dialect;
import org.hibernate.engine.jdbc.env.internal.QualifiedObjectNameFormatterStandardImpl;
import org.hibernate.engine.jdbc.env.spi.NameQualifierSupport;
import org.hibernate.engine.jdbc.env.spi.QualifiedObjectNameFormatter;
import org.hibernate.mapping.Column;
import org.hibernate.mapping.Table;
import org.hibernate.mapping.UserDefinedObjectType;
import org.hibernate.tool.schema.spi.StandardUserDefinedTypeExporter;
import org.hibernate.testing.orm.junit.BaseUnitTest;
import org.hibernate.testing.orm.junit.Jira;
import org.hibernate.testing.orm.junit.JiraKey;
import org.hibernate.testing.DialectTestSupport;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

/// Verifies rendering by community schema-exporter implementations using the
/// supported strategy and composition surface.
///
/// @author Steve Ebersole
@BaseUnitTest
class SchemaExporterRenderingTest {
	@Test
	void communityDialectProfilesAreStable() {
		for ( Dialect dialect : java.util.List.of(
				new GaussDBDialect(),
				new H2LegacyDialect(),
				new InformixDialect(),
				new MySQLLegacyDialect(),
				new SQLServerLegacyDialect() ) ) {
			assertThat( dialect.getIfExistsSupport() ).isSameAs( dialect.getIfExistsSupport() );
			assertThat( dialect.getSchemaDropSupport() ).isSameAs( dialect.getSchemaDropSupport() );
		}
	}

	@Test
	void rendersGaussDbTableThroughSupportedExporter() {
		final Dialect dialect = new GaussDBDialect();
		assertThat( dialect.getTableExporter().getSqlCreateStrings(
				new Table( "test", "orders" ),
				null,
				new TestContext( dialect )
		)[0] ).startsWith( DialectTestSupport.createTableCommand( dialect ) ).contains( "orders" );
	}

	@Test
	void rendersInformixTableThroughSupportedExporter() {
		final Dialect dialect = new InformixDialect();
		assertThat( dialect.getTableExporter().getSqlCreateStrings(
				new Table( "test", "orders" ),
				null,
				new TestContext( dialect )
		)[0] ).startsWith( DialectTestSupport.createTableCommand( dialect ) ).contains( "orders" );
	}

	@Test
	void preservesFirebirdDescendingIndexRenderingAndStandardDrop() {
		final Dialect dialect = new FirebirdDialect();
		final var index = index( "ix_orders_name", "desc" );

		assertThat( dialect.getIndexExporter().getSqlCreateStrings(
				index,
				null,
				new TestContext( dialect )
		) ).containsExactly( "create desc index ix_orders_name on orders (name)" );
		assertThat( dialect.getIndexExporter().getSqlDropStrings(
				index,
				null,
				new TestContext( dialect )
		) ).containsExactly( "drop index ix_orders_name" );
	}

	@Test
	void preservesTeradataIndexRenderingAndStandardDrop() {
		final Dialect dialect = new TeradataDialect();
		final var index = index( "ix_orders_name", null );

		assertThat( dialect.getIndexExporter().getSqlCreateStrings(
				index,
				null,
				new TestContext( dialect )
		) ).containsExactly( "create index ix_orders_name(name) on orders" );
		assertThat( dialect.getIndexExporter().getSqlDropStrings(
				index,
				null,
				new TestContext( dialect )
		) ).containsExactly( "drop index orders.ix_orders_name" );
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-12208")
	void preservesQuotedTeradataIndexName() {
		final Dialect dialect = new TeradataDialect();
		final var index = index( "`Role`", null );
		final var context = new TestContext( dialect );

		assertThat( dialect.getIndexExporter().getSqlCreateStrings( index, null, context ) )
				.containsExactly( "create index \"Role\"(name) on orders" );
		assertThat( dialect.getIndexExporter().getSqlDropStrings( index, null, context ) )
				.containsExactly( "drop index orders.\"Role\"" );
	}

	@Test
	@JiraKey("HHH-18422")
	void rendersSqlCommentsForSQLite() {
		final Dialect dialect = new SQLiteDialect();
		try ( var registry = new StandardServiceRegistryBuilder()
				.applySetting( AvailableSettings.DIALECT, dialect )
				.applySetting( AvailableSettings.ALLOW_METADATA_ON_BOOT, false )
				.build() ) {
			final var metadata = new MetadataSources( registry )
					.addAnnotatedClass( CommentedEntity.class )
					.buildMetadata();
			final var table = metadata.getEntityBinding( CommentedEntity.class.getName() ).getTable();
			assertThat( dialect.getTableExporter().getSqlCreateStrings(
					table, metadata, new TestContext( dialect )
			) ).containsExactly( "create table CommentedEntity (id bigint not null /* Column comment */, primary key (id)) /* Table comment */" );
		}
	}

	@Test
	void omitsBlankTableColumnAndTypeComments() {
		for ( Dialect dialect : java.util.List.of(
				new SQLiteDialect(), new H2LegacyDialect(), new MySQLLegacyDialect(), new HANALegacyDialect() ) ) {
			try ( var registry = new StandardServiceRegistryBuilder()
					.applySetting( AvailableSettings.DIALECT, dialect )
					.applySetting( AvailableSettings.ALLOW_METADATA_ON_BOOT, false )
					.build() ) {
				final var metadata = new MetadataSources( registry )
						.addAnnotatedClass( CommentedEntity.class )
						.buildMetadata();
				final var table = metadata.getEntityBinding( CommentedEntity.class.getName() ).getTable();
				final var type = new UserDefinedObjectType(
						"orm", metadata.getDatabase().getDefaultNamespace(), Identifier.toIdentifier( "commented_type" ) );
				table.setComment( null );
				for ( var column : table.getColumns() ) {
					column.setComment( null );
					type.addColumn( column );
				}
				final var context = new TestContext( dialect );
				final var typeExporter = new StandardUserDefinedTypeExporter( dialect );
				final var tableSql = dialect.getTableExporter().getSqlCreateStrings( table, metadata, context );
				final var typeSql = typeExporter.getSqlCreateStrings( type, metadata, context );
				for ( var comment : java.util.List.of( "", " \t\n" ) ) {
					table.setComment( comment );
					type.setComment( comment );
					table.getColumns().forEach( column -> column.setComment( comment ) );
					assertThat( dialect.getTableExporter().getSqlCreateStrings( table, metadata, context ) )
							.containsExactly( tableSql );
					assertThat( typeExporter.getSqlCreateStrings( type, metadata, context ) )
							.containsExactly( typeSql );
				}
			}
		}
	}

	@Entity(name = "CommentedEntity")
	@jakarta.persistence.Table(comment = "Table comment")
	static class CommentedEntity {
		@Id
		@jakarta.persistence.Column(comment = "Column comment")
		long id;
	}

	private static org.hibernate.mapping.Index index(String name, String order) {
		final Table table = new Table( "test", "orders" );
		final var index = table.getOrCreateIndex( name );
		index.addColumn( new Column( "name" ), order );
		return index;
	}

	private record TestContext(Dialect dialect) implements SqlStringGenerationContext {
		private QualifiedObjectNameFormatter nameFormatter() {
			return new QualifiedObjectNameFormatterStandardImpl( NameQualifierSupport.BOTH, dialect.getCatalogSeparator() );
		}

		@Override
		public Dialect getDialect() {
			return dialect;
		}

		@Override
		public Identifier toIdentifier(String text) {
			return Identifier.toIdentifier( text );
		}

		@Override
		public Identifier getDefaultCatalog() {
			return null;
		}

		@Override
		public Identifier getDefaultSchema() {
			return null;
		}

		@Override
		public String format(QualifiedTableName qualifiedName) {
			return nameFormatter().format( qualifiedName, dialect );
		}

		@Override
		public String format(QualifiedSequenceName qualifiedName) {
			return nameFormatter().format( qualifiedName, dialect );
		}

		@Override
		public String format(QualifiedName qualifiedName) {
			return nameFormatter().format( qualifiedName, dialect );
		}

		@Override
		public String formatWithoutCatalog(QualifiedSequenceName qualifiedName) {
			return nameFormatter().format( qualifiedName, dialect );
		}

		@Override
		public boolean isMigration() {
			return false;
		}
	}
}
