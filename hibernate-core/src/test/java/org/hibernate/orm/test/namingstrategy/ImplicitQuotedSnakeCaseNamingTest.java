package org.hibernate.orm.test.namingstrategy;

import org.hibernate.MappingException;
import org.hibernate.boot.MetadataSources;
import org.hibernate.boot.model.naming.Identifier;
import org.hibernate.boot.model.naming.ImplicitNamingStrategyJpaCompliantImpl;
import org.hibernate.boot.model.naming.PhysicalNamingStrategySnakeCaseImpl;
import org.hibernate.boot.model.naming.PhysicalNamingStrategyStandardImpl;
import org.hibernate.cfg.MappingSettings;
import org.hibernate.dialect.H2Dialect;

import org.hibernate.testing.orm.junit.BaseUnitTest;
import org.hibernate.testing.orm.junit.JiraKey;
import org.hibernate.testing.orm.junit.RequiresDialect;
import org.hibernate.testing.util.ServiceRegistryUtil;
import org.junit.jupiter.api.Test;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.SecondaryTable;
import jakarta.persistence.Table;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

@BaseUnitTest
@JiraKey("HHH-19954")
@RequiresDialect(H2Dialect.class)
class ImplicitQuotedSnakeCaseNamingTest {
	@Test
	void globallyQuotedImplicitName() {
		assertTableName( User.class, true, false, "user", true );
	}

	@Test
	void automaticallyQuotedKeyword() {
		assertTableName( User.class, false, true, "user", true );
	}

	@Test
	void globallyQuotedCamelCaseName() {
		assertTableName( CustomerOrder.class, true, false, "customer_order", true );
	}

	@Test
	void unquotedImplicitName() {
		assertTableName( CustomerOrder.class, false, false, "customer_order", false );
	}

	@Test
	void explicitlyQuotedName() {
		assertTableName( ExplicitTable.class, true, true, "Preserve_Case", true );
	}

	@Test
	void automaticallyQuotedExplicitTableName() {
		assertTableName( ExplicitUnquotedTable.class, true, false, "explicit_order", true );
	}

	@Test
	void manuallyQuotedIdentifierWithoutExplicitNameFlag() {
		final var strategy = new PhysicalNamingStrategySnakeCaseImpl();
		final var quoted = Identifier.toIdentifier( "ManualCase", true );
		assertEquals( quoted, strategy.toPhysicalTableName( quoted, null ) );
	}

	@Test
	void mixedQuotingMustNotSilentlyShareDifferentPhysicalTables() {
		assertConflictingTables( CustomerOrder.class, DeliberatelyQuotedCustomerOrder.class );
		assertConflictingTables( DeliberatelyQuotedCustomerOrder.class, CustomerOrder.class );
	}

	@Test
	void mixedQuotingCanShareTheSamePhysicalTable() {
		try (var registry = ServiceRegistryUtil.serviceRegistryBuilder()
				.applySetting( MappingSettings.GLOBALLY_QUOTED_IDENTIFIERS, true )
				.applySetting( MappingSettings.PHYSICAL_NAMING_STRATEGY, PhysicalNamingStrategyStandardImpl.class )
				.build()) {
			final var metadata = new MetadataSources( registry )
					.addAnnotatedClass( CustomerOrder.class )
					.addAnnotatedClass( DeliberatelyQuotedCustomerOrder.class )
					.buildMetadata();
			assertSame( metadata.getEntityBinding( CustomerOrder.class.getName() ).getTable(),
					metadata.getEntityBinding( DeliberatelyQuotedCustomerOrder.class.getName() ).getTable() );
		}
	}

	@Test
	void deliberateQuotesStillUseSubclassHook() {
		final var strategy = new PhysicalNamingStrategySnakeCaseImpl() {
			@Override
			protected Identifier quotedIdentifier(Identifier name) {
				return Identifier.toIdentifier( "CustomQuoted", true );
			}
		};
		assertEquals( Identifier.toIdentifier( "CustomQuoted", true ),
				strategy.toPhysicalTableName( Identifier.toIdentifier( "CustomerOrder", true ), null ) );
	}

	private static void assertConflictingTables(Class<?> first, Class<?> second) {
		try (var registry = ServiceRegistryUtil.serviceRegistryBuilder()
				.applySetting( MappingSettings.GLOBALLY_QUOTED_IDENTIFIERS, true )
				.applySetting( MappingSettings.PHYSICAL_NAMING_STRATEGY, PhysicalNamingStrategySnakeCaseImpl.class )
				.build()) {
			final var exception = assertThrows( MappingException.class, () -> new MetadataSources( registry )
					.addAnnotatedClass( first )
					.addAnnotatedClass( second )
					.buildMetadata() );
			assertTrue( exception.getMessage().contains( "Conflicting physical table names" ) );
		}
	}

	private static void assertTableName(
			Class<?> entityClass,
			boolean globallyQuoted,
			boolean autoQuoteKeyword,
			String expectedName,
			boolean expectedQuoted) {
		try (var registry = ServiceRegistryUtil.serviceRegistryBuilder()
				.applySetting( MappingSettings.GLOBALLY_QUOTED_IDENTIFIERS, globallyQuoted )
				.applySetting( MappingSettings.KEYWORD_AUTO_QUOTING_ENABLED, autoQuoteKeyword )
				.applySetting( MappingSettings.PHYSICAL_NAMING_STRATEGY, PhysicalNamingStrategySnakeCaseImpl.class )
				.applySetting( MappingSettings.IMPLICIT_NAMING_STRATEGY, ImplicitNamingStrategyJpaCompliantImpl.class )
				.build()) {
			final var metadata = new MetadataSources( registry ).addAnnotatedClass( entityClass ).buildMetadata();
			final var binding = metadata.getEntityBinding( entityClass.getName() );
			final var table = binding.getTable();
			assertEquals( expectedName, table.getName() );
			assertEquals( expectedQuoted, table.isQuoted() );
			if ( entityClass == ExplicitUnquotedTable.class ) {
				final var secondary = binding.getProperty( "secondaryValue" ).getValue().getTable();
				assertEquals( "secondary_detail", secondary.getName() );
				assertTrue( secondary.isQuoted() );
				assertEquals( "PreserveColumn", binding.getProperty( "secondaryValue" ).getValue().getColumns().get( 0 ).getName() );
			}
		}
	}

	@Entity(name = "User")
	static class User {
		@Id
		Long id;
	}

	@Entity(name = "CustomerOrder")
	static class CustomerOrder {
		@Id
		Long id;
	}

	@Entity
	@Table(name = "`CustomerOrder`")
	static class DeliberatelyQuotedCustomerOrder {
		@Id
		Long id;
	}

	@Entity
	@Table(name = "ExplicitOrder")
	@SecondaryTable(name = "SecondaryDetail")
	static class ExplicitUnquotedTable {
		@Id
		Long id;

		@Column(name = "PreserveColumn", table = "SecondaryDetail")
		String secondaryValue;
	}

	@Entity
	@Table(name = "`Preserve_Case`")
	static class ExplicitTable {
		@Id
		Long id;
	}
}
