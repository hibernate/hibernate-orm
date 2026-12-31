package org.hibernate.orm.test.mapping.basic;

import jakarta.persistence.Column;
import jakarta.persistence.Convert;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;

import org.hibernate.annotations.Nationalized;
import org.hibernate.dialect.type.spi.NationalizationSupport;
import org.hibernate.type.YesNoConverter;
import org.hibernate.type.descriptor.java.CharacterJavaType;
import org.hibernate.type.descriptor.java.CoercionException;
import org.hibernate.type.descriptor.java.StringJavaType;
import org.hibernate.type.descriptor.jdbc.CharJdbcType;
import org.hibernate.type.descriptor.jdbc.VarcharJdbcType;

import org.hibernate.testing.orm.junit.DomainModel;
import org.hibernate.testing.orm.junit.Jira;
import org.hibernate.testing.orm.junit.SessionFactory;
import org.hibernate.testing.orm.junit.SessionFactoryScope;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

@DomainModel(annotatedClasses = PaddedCharacterTest.PaddedFlag.class)
@SessionFactory(exportSchema = false)
class PaddedCharacterTest {
	@BeforeAll
	void setUp(SessionFactoryScope scope) {
		// The existing table has no generated Boolean check constraints.
		var dialect = scope.getSessionFactory().getJdbcServices().getDialect();
		var nationalizedType = dialect.getNationalizationSupport() == NationalizationSupport.EXPLICIT ? "nchar" : "char";
		scope.inTransaction( session -> session.doWork( connection -> {
			try ( var statement = connection.createStatement() ) {
				statement.execute(
						"create table PaddedFlag (id integer primary key, flag char(2), "
								+ "nationalizedFlag " + nationalizedType + "(3), invalidValue varchar(3), paddedValue varchar(3))"
				);
				statement.executeUpdate( "insert into PaddedFlag values (1, 'N', 'Y', 'NY', 'N  ')" );
			}
		} ) );
	}

	@AfterAll
	void tearDown(SessionFactoryScope scope) {
		scope.inTransaction( session -> session.createNativeMutationQuery( "drop table PaddedFlag" ).execute() );
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21476")
	void readPaddedFlags(SessionFactoryScope scope) {
		scope.inTransaction( session -> {
			var row = session.find( PaddedFlag.class, 1 );
			assertEquals( Boolean.FALSE, row.flag );
			assertEquals( Boolean.TRUE, row.nationalizedFlag );
		} );
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21476")
	void preserveCharacterValidation(SessionFactoryScope scope) {
		var sql = "select invalidValue, paddedValue, paddedValue, paddedValue from PaddedFlag";
		var options = scope.getSessionFactory().getWrapperOptions();
		var character = CharJdbcType.INSTANCE.getExtractor( CharacterJavaType.INSTANCE );
		var varchar = VarcharJdbcType.INSTANCE.getExtractor( CharacterJavaType.INSTANCE );
		var string = CharJdbcType.INSTANCE.getExtractor( StringJavaType.INSTANCE );
		scope.inTransaction( session -> session.doWork( connection -> {
			try ( var statement = connection.createStatement();
					var results = statement.executeQuery( sql ) ) {
				assertTrue( results.next() );
				assertThrows( CoercionException.class, () -> character.extract( results, 1, options ) );
				assertEquals( "N  ", string.extract( results, 2, options ) );
				assertThrows( CoercionException.class, () -> varchar.extract( results, 3, options ) );
				assertEquals( Character.valueOf( 'N' ), character.extract( results, 4, options ) );
			}
		} ) );
	}

	@Entity(name = "PaddedFlag")
	static class PaddedFlag {
		@Id
		Integer id;

		@Column(length = 2)
		@Convert(converter = YesNoConverter.class)
		Boolean flag;

		@Nationalized
		@Column(length = 3)
		@Convert(converter = YesNoConverter.class)
		Boolean nationalizedFlag;
	}
}
