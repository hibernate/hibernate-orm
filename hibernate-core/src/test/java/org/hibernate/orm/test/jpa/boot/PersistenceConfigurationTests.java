package org.hibernate.orm.test.jpa.boot;

import java.io.StringWriter;
import java.net.URI;
import java.util.List;
import java.util.Locale;

import org.hibernate.cfg.JdbcSettings;
import org.hibernate.SessionFactory;
import org.hibernate.dialect.H2Dialect;
import org.hibernate.engine.spi.SessionFactoryImplementor;
import org.hibernate.jpa.HibernatePersistenceConfiguration;
import org.hibernate.jpa.HibernatePersistenceProvider;
import org.hibernate.tool.schema.Action;

import org.hibernate.testing.env.TestingDatabaseInfo;
import org.hibernate.testing.orm.domain.library.Book;
import org.hibernate.testing.orm.domain.library.Person;
import org.hibernate.testing.orm.junit.JiraKey;
import org.hibernate.testing.orm.junit.RequiresDialect;
import org.hibernate.testing.transaction.TransactionUtil2;
import org.junit.jupiter.api.Test;

import jakarta.persistence.EntityManagerFactory;
import jakarta.persistence.Persistence;
import jakarta.persistence.PersistenceConfiguration;
import jakarta.persistence.SchemaManagementAction;

import static jakarta.persistence.PersistenceConfiguration.JDBC_PASSWORD;
import static jakarta.persistence.PersistenceConfiguration.JDBC_URL;
import static jakarta.persistence.PersistenceConfiguration.JDBC_USER;
import static jakarta.persistence.PersistenceConfiguration.SCHEMAGEN_CREATE_TARGET;
import static org.assertj.core.api.Assertions.assertThat;
import static org.hibernate.cfg.PersistenceSettings.JAKARTA_PERSISTENCE_PROVIDER;

/**
 * Simple tests for {@linkplain PersistenceConfiguration} and {@linkplain HibernatePersistenceConfiguration}.
 *
 * @author Steve Ebersole
 */
public class PersistenceConfigurationTests {
	@Test
	@RequiresDialect( H2Dialect.class )
	void testBaseJpa() {
		try (EntityManagerFactory emf = new PersistenceConfiguration( "emf" ).createEntityManagerFactory()) {
			assert emf.isOpen();
		}
		try (SessionFactory emf = new HibernatePersistenceConfiguration( "emf" ).createEntityManagerFactory()) {
			assert emf.isOpen();
		}
	}

	@Test
	@JiraKey( "HHH-21138" )
	void testOtherProviderNamed() {
		final HibernatePersistenceProvider provider = new HibernatePersistenceProvider();

		final PersistenceConfiguration cfg1 = new PersistenceConfiguration( "emf" ).provider( "org.example.OtherProvider" );
		assertThat( provider.createEntityManagerFactory( cfg1 ) ).isNull();
		assertThat( provider.generateSchema( cfg1 ) ).isFalse();

		final PersistenceConfiguration cfg2 = new PersistenceConfiguration( "emf" )
				.property( JAKARTA_PERSISTENCE_PROVIDER, "org.example.OtherProvider" );
		assertThat( provider.createEntityManagerFactory( cfg2 ) ).isNull();
		assertThat( provider.generateSchema( cfg2 ) ).isFalse();
	}

	@Test
	@JiraKey( "HHH-21138" )
	@RequiresDialect( H2Dialect.class )
	void testHibernateProviderNamed() {
		final PersistenceConfiguration cfg = new PersistenceConfiguration( "emf" )
				.provider( HibernatePersistenceProvider.class.getName() );
		try (EntityManagerFactory emf = new HibernatePersistenceProvider().createEntityManagerFactory( cfg )) {
			assertThat( emf ).isNotNull();
			assert emf.isOpen();
		}
	}

	@Test
	@RequiresDialect( H2Dialect.class )
	void testCallPersistence() {
		final PersistenceConfiguration cfg1 = new PersistenceConfiguration( "emf" );
		try (EntityManagerFactory emf = Persistence.createEntityManagerFactory( cfg1 )) {
			assert emf.isOpen();
		}

		final HibernatePersistenceConfiguration cfg2 = new HibernatePersistenceConfiguration( "emf" );
		try (EntityManagerFactory emf = Persistence.createEntityManagerFactory( cfg2 )) {
			assert emf.isOpen();
		}
	}

	@Test
	@RequiresDialect( H2Dialect.class )
	void testJdbcData() {
		final PersistenceConfiguration cfg = new PersistenceConfiguration( "emf" );
		TestingDatabaseInfo.forEachSetting( cfg::property );
		try (EntityManagerFactory emf = cfg.createEntityManagerFactory()) {
			assert emf.isOpen();
		}

		final PersistenceConfiguration cfg2 = new PersistenceConfiguration( "emf" );
		TestingDatabaseInfo.forEachSetting( cfg2::property );
		try (EntityManagerFactory emf = cfg2.createEntityManagerFactory()) {
			assert emf.isOpen();
		}

		final PersistenceConfiguration cfg3 = new HibernatePersistenceConfiguration( "emf" );
		TestingDatabaseInfo.forEachSetting( cfg3::property );
		try (EntityManagerFactory emf = cfg3.createEntityManagerFactory()) {
			assert emf.isOpen();
		}

		final PersistenceConfiguration cfg4 = new HibernatePersistenceConfiguration( "emf" )
				.jdbcDriver( TestingDatabaseInfo.DRIVER )
				.jdbcUrl( TestingDatabaseInfo.URL )
				.jdbcUsername( TestingDatabaseInfo.USER )
				.jdbcPassword( TestingDatabaseInfo.PASS );
		try (EntityManagerFactory emf = cfg4.createEntityManagerFactory()) {
			assert emf.isOpen();
		}
	}

	@Test
	@RequiresDialect( H2Dialect.class )
	void testSchemaManagementActions() {
		final var createScript = new StringWriter();
		final var cfg = new PersistenceConfiguration( "emf-schema-management-actions" );
		TestingDatabaseInfo.forEachSetting( cfg::property );
		// NOTE : Using Persistence.ConnectionProperties.JDBC_URL means that this setting gets overridden
		// 		by the URL from the environment under JdbcSettings.URL during "normalizing settings".
		//		So use JdbcSettings.URL directly.  Without this, the table is left in the schema afterward
		//		which causes problems for other tests in the suite.
		cfg.property(
						JdbcSettings.URL,
						"jdbc:h2:mem:db_persistence_configuration_schema_management;"
								+ "DB_CLOSE_DELAY=-1;LOCK_TIMEOUT=10000;DB_CLOSE_ON_EXIT=FALSE"
				)
				.property( SCHEMAGEN_CREATE_TARGET, createScript )
				.schemaManagementDatabaseAction( SchemaManagementAction.DROP_AND_CREATE )
				.schemaManagementScriptsAction( SchemaManagementAction.CREATE )
				.managedClass( Book.class )
				.managedClass( Person.class );

		try ( var emf = cfg.createEntityManagerFactory() ) {
			assertThat( emf.isOpen() ).isTrue();
			TransactionUtil2.inTransaction( emf.unwrap( SessionFactoryImplementor.class ), (em) -> {
				em.createSelectionQuery( "from Book", Book.class ).list();
			} );
		}

		final String script = createScript.toString().toLowerCase( Locale.ROOT );
		assertThat( script ).contains( "create table books" );
		assertThat( script ).doesNotContain( "drop table" );
	}

	@Test
	@RequiresDialect( H2Dialect.class )
	public void testForUserGuide() {
		{
			//tag::example-bootstrap-standard-PersistenceConfiguration[]
			final PersistenceConfiguration cfg = new PersistenceConfiguration( "emf" )
					.property( JDBC_URL, "jdbc:h2:mem:db1" )
					.property( JDBC_USER, "sa" )
					.property( JDBC_PASSWORD, "" );
			try (EntityManagerFactory emf = cfg.createEntityManagerFactory()) {
				assert emf.isOpen();
			}
			//end::example-bootstrap-standard-PersistenceConfiguration[]
		}

		{
			//tag::example-bootstrap-standard-HibernatePersistenceConfiguration[]
			final PersistenceConfiguration cfg = new HibernatePersistenceConfiguration( "emf" )
					.jdbcUrl( "jdbc:h2:mem:db1" )
					.jdbcUsername( "sa" )
					.jdbcPassword( "" );
			try (EntityManagerFactory emf = cfg.createEntityManagerFactory()) {
				assert emf.isOpen();
			}
			//end::example-bootstrap-standard-HibernatePersistenceConfiguration[]
		}
	}

	@Test
	@RequiresDialect( H2Dialect.class )
	public void testVarargs() {
		final PersistenceConfiguration cfg = new HibernatePersistenceConfiguration( "emf" )
				.jdbcUrl( "jdbc:h2:mem:db1" )
				.jdbcUsername( "sa" )
				.jdbcPassword( "" )
				.schemaToolingAction( Action.CREATE_DROP )
				.managedClasses( Book.class, Person.class );
		try (EntityManagerFactory emf = cfg.createEntityManagerFactory()) {
			assert emf.isOpen();
			TransactionUtil2.inTransaction( emf.unwrap( SessionFactoryImplementor.class ), (em) -> {
				em.createSelectionQuery( "from Book", Book.class ).list();
			} );
		}
	}

	@Test
	@RequiresDialect( H2Dialect.class )
	public void testVarargs2() {
		final PersistenceConfiguration cfg = new HibernatePersistenceConfiguration( "emf" )
				.jdbcUrl( "jdbc:h2:mem:db1" )
				.jdbcUsername( "sa" )
				.jdbcPassword( "" )
				.schemaToolingAction( Action.CREATE_DROP )
				.managedClasses( List.of( Book.class, Person.class ) );
		try (EntityManagerFactory emf = cfg.createEntityManagerFactory()) {
			assert emf.isOpen();
			TransactionUtil2.inTransaction( emf.unwrap( SessionFactoryImplementor.class ), (em) -> {
				em.createSelectionQuery( "from Book", Book.class ).list();
			} );
		}
	}

	@Test
	public void testHibernateSourceForms() throws Exception {
		final var mappingFileUri = URI.create( "file:/tmp/mapping.xml" );
		final var mappingFileUrl = URI.create( "file:/tmp/mapping.orm.xml" ).toURL();
		final var cfg = new HibernatePersistenceConfiguration( "emf" )
				.managedClassName( Book.class.getName() )
				.managedClassNames( Person.class.getName() )
				.packageName( Book.class.getPackage() )
				.packageNames( Person.class.getPackage().getName() )
				.mappingResource( "META-INF/orm.xml" )
				.mappingResources( "org/hibernate/example/Product.orm.xml" )
				.mappingFile( mappingFileUri )
				.mappingFile( mappingFileUrl );

		assertThat( cfg.managedClassNames() ).contains( Book.class.getName(), Person.class.getName() );
		assertThat( cfg.packageNames() ).contains( Book.class.getPackage().getName(), Person.class.getPackage().getName() );
		assertThat( cfg.mappingFiles() ).contains( "META-INF/orm.xml", "org/hibernate/example/Product.orm.xml" );
		assertThat( cfg.mappingFileUris() ).contains( mappingFileUri );
		assertThat( cfg.mappingFileUrls() ).contains( mappingFileUrl );
	}
}
