package org.hibernate.orm.test.tool.schema;

import java.sql.DatabaseMetaData;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.Map;

import org.hibernate.boot.model.naming.Identifier;
import org.hibernate.dialect.MariaDBDialect;
import org.hibernate.dialect.MySQLDialect;
import org.hibernate.engine.config.internal.ConfigurationServiceImpl;
import org.hibernate.engine.config.spi.ConfigurationService;
import org.hibernate.engine.jdbc.env.spi.IdentifierHelper;
import org.hibernate.engine.jdbc.env.spi.JdbcEnvironment;
import org.hibernate.service.ServiceRegistry;
import org.hibernate.testing.orm.junit.JiraKey;
import org.hibernate.tool.schema.extract.internal.InformationExtractorMySQLImpl;
import org.hibernate.tool.schema.extract.spi.ExtractionContext;
import org.hibernate.tool.schema.extract.spi.TableInformation;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.ArgumentMatchers.nullable;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

@JiraKey("HHH-21462")
class MySQLTableInformationCatalogTest {

	private static final Identifier TABLE_NAME = Identifier.toIdentifier( "item" );
	private static final String CURRENT = "current_db";
	private static final String OTHER = "other_db";

	@Test
	void ignoresTableInAnotherCatalogWhenCurrentCatalogIsKnown() throws SQLException {
		final var extractor = extractor( CURRENT, null, OTHER );
		assertNull( extractor.getTable( null, null, TABLE_NAME ) );
	}

	@Test
	void findsTableInCurrentCatalog() throws SQLException {
		final var extractor = extractor( CURRENT, null, CURRENT );
		assertEquals( Identifier.toIdentifier( CURRENT ), extractor.getTable( null, null, TABLE_NAME ).getName().getCatalogName() );
	}

	@Test
	void findsTableInExplicitCatalog() throws SQLException {
		final var extractor = extractor( CURRENT, null, OTHER );
		assertEquals( Identifier.toIdentifier( OTHER ), extractor.getTable( Identifier.toIdentifier( OTHER ), null, TABLE_NAME ).getName().getCatalogName() );
	}

	@Test
	void findsTableInDefaultCatalog() throws SQLException {
		final var extractor = extractor( CURRENT, OTHER, OTHER );
		assertEquals( Identifier.toIdentifier( OTHER ), extractor.getTable( null, null, TABLE_NAME ).getName().getCatalogName() );
	}

	@Test
	void retainsFallbackWhenCatalogIsUnknown() throws SQLException {
		final var extractor = extractor( null, null, OTHER );
		assertEquals( Identifier.toIdentifier( OTHER ), extractor.getTable( null, null, TABLE_NAME ).getName().getCatalogName() );
	}

	@Test
	void usesMySQLExtractorForBothDialects() throws SQLException {
		for ( var dialect : new MySQLDialect[] { new MySQLDialect(), new MariaDBDialect() } ) {
			assertInstanceOf( InformationExtractorMySQLImpl.class,
					dialect.getInformationExtractor( context( dialect, CURRENT, null, CURRENT ) ) );
		}
	}

	private InformationExtractorMySQLImpl extractor(String current, String defaultCatalog, String existingCatalog)
			throws SQLException {
		return new InformationExtractorMySQLImpl( context( new MySQLDialect(), current, defaultCatalog, existingCatalog ) ) {
			@Override
			protected void addColumns(TableInformation tableInformation) {
				// This fixture only covers table discovery, not column metadata.
			}
		};
	}

	private ExtractionContext context(MySQLDialect dialect, String current, String defaultCatalog, String existingCatalog)
			throws SQLException {
		final var context = mock( ExtractionContext.class );
		final var registry = mock( ServiceRegistry.class );
		final var environment = mock( JdbcEnvironment.class );
		final var helper = mock( IdentifierHelper.class );
		final var metadata = mock( DatabaseMetaData.class );
		when( context.getServiceRegistry() ).thenReturn( registry );
		when( registry.requireService( ConfigurationService.class ) ).thenReturn( new ConfigurationServiceImpl( Map.of() ) );
		when( context.getJdbcEnvironment() ).thenReturn( environment );
		when( environment.getDialect() ).thenReturn( dialect );
		when( environment.getNameQualifierSupport() ).thenReturn( dialect.getNameQualifierSupport() );
		when( environment.getCurrentCatalog() ).thenReturn( Identifier.toIdentifier( current ) );
		when( context.getDefaultCatalog() ).thenReturn( Identifier.toIdentifier( defaultCatalog ) );
		when( environment.getIdentifierHelper() ).thenReturn( helper );
		when( helper.toMetaDataObjectName( any( Identifier.class ) ) ).thenAnswer( invocation ->
				invocation.<Identifier>getArgument( 0 ).getText() );
		when( context.getJdbcDatabaseMetaData() ).thenReturn( metadata );
		when( metadata.getTables( nullable( String.class ), isNull(), eq( TABLE_NAME.getText() ), any( String[].class ) ) )
				.thenAnswer( invocation -> {
					final String catalog = invocation.getArgument( 0 );
					final var rows = mock( ResultSet.class );
					final boolean present = catalog == null || existingCatalog.equals( catalog );
					when( rows.next() ).thenReturn( present, false );
					if ( present ) {
						when( rows.getString( "TABLE_CAT" ) ).thenReturn( existingCatalog );
						when( rows.getString( "TABLE_NAME" ) ).thenReturn( TABLE_NAME.getText() );
						when( rows.getString( "TABLE_TYPE" ) ).thenReturn( "TABLE" );
					}
					return rows;
				} );
		return context;
	}
}
