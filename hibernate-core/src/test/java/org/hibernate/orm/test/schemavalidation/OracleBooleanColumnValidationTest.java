package org.hibernate.orm.test.schemavalidation;

import org.hibernate.boot.model.naming.Identifier;
import org.hibernate.boot.spi.MetadataImplementor;
import org.hibernate.dialect.DatabaseVersion;
import org.hibernate.dialect.OracleDialect;
import org.hibernate.mapping.Column;
import org.hibernate.mapping.Table;
import org.hibernate.tool.schema.extract.internal.ColumnInformationImpl;
import org.hibernate.tool.schema.internal.ColumnDefinitions;
import org.hibernate.tool.schema.internal.GroupedSchemaValidatorImpl;
import org.hibernate.tool.schema.spi.SchemaManagementException;

import org.hibernate.testing.orm.junit.DomainModel;
import org.hibernate.testing.orm.junit.DomainModelScope;
import org.hibernate.testing.orm.junit.JiraKey;
import org.junit.jupiter.api.Test;

import jakarta.persistence.Entity;
import jakarta.persistence.Id;

import static org.hibernate.type.SqlTypes.BOOLEAN;
import static org.hibernate.type.SqlTypes.INTEGER;
import static org.hibernate.type.SqlTypes.NUMERIC;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

@JiraKey("HHH-19135")
@DomainModel(annotatedClasses = OracleBooleanColumnValidationTest.TestEntity.class)
class OracleBooleanColumnValidationTest {
	private static final OracleDialect DIALECT = new OracleDialect( DatabaseVersion.make( 23 ) );
	private static final TestValidator VALIDATOR = new TestValidator();

	@Test
	void validatesLegacyNumberBoolean(DomainModelScope scope) {
		assertTrue( matches( scope.getDomainModel(), BOOLEAN, "boolean", NUMERIC, "NUMBER", 1, 0 ) );
	}

	@Test
	void validatesNativeBoolean(DomainModelScope scope) {
		assertTrue( matches( scope.getDomainModel(), BOOLEAN, "boolean", BOOLEAN, "BOOLEAN", 0, 0 ) );
	}

	@Test
	void rejectsOtherNumericColumns(DomainModelScope scope) {
		assertFalse( matches( scope.getDomainModel(), BOOLEAN, "boolean", NUMERIC, "NUMBER", 2, 0 ) );
		assertFalse( matches( scope.getDomainModel(), BOOLEAN, "boolean", NUMERIC, "NUMBER", 1, 1 ) );
		assertFalse( matches( scope.getDomainModel(), BOOLEAN, "boolean", NUMERIC, "NUMBER", 0, 0 ) );
	}

	@Test
	void retainsNumericColumnCompatibility(DomainModelScope scope) {
		assertTrue( matches( scope.getDomainModel(), INTEGER, "number(10,0)", NUMERIC, "NUMBER", 1, 0 ) );
	}

	@Test
	void doesNotChangeMigrationTypeMatching(DomainModelScope scope) {
		final var column = new Column( "flag" );
		column.setSqlTypeCode( BOOLEAN );
		column.setSqlType( "boolean" );
		assertFalse( ColumnDefinitions.hasMatchingType(
				column, new ColumnInformationImpl( null, Identifier.toIdentifier( "flag" ), NUMERIC, "NUMBER", 1, 0, false ),
				scope.getDomainModel(), DIALECT
		) );
	}

	private static boolean matches(
			MetadataImplementor metadata,
			int expectedType,
			String expectedTypeName,
			int actualType,
			String actualTypeName,
			int precision,
			int scale) {
		final var column = new Column( "flag" );
		column.setSqlTypeCode( expectedType );
		column.setSqlType( expectedTypeName );
		final var information = new ColumnInformationImpl(
				null,
				Identifier.toIdentifier( "flag" ),
				actualType,
				actualTypeName,
				precision,
				scale,
				false
		);
		return VALIDATOR.matches( column, information, metadata );
	}

	private static class TestValidator extends GroupedSchemaValidatorImpl {
		TestValidator() {
			super( null, null );
		}

		boolean matches(Column column, ColumnInformationImpl information, MetadataImplementor metadata) {
			try {
				validateColumnType( new Table( "orm", "test_entity" ), column, information, metadata, DIALECT );
				return true;
			}
			catch (SchemaManagementException e) {
				return false;
			}
		}
	}

	@Entity(name = "TestEntity")
	static class TestEntity {
		@Id
		Integer id;
	}
}
