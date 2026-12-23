package org.hibernate.orm.test.type.serialization;

import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.annotations.JavaType;
import org.hibernate.type.descriptor.java.AbstractClassJavaType;
import org.hibernate.type.descriptor.jdbc.JdbcType;
import org.hibernate.type.descriptor.jdbc.JdbcTypeIndicators;
import org.hibernate.type.descriptor.WrapperOptions;
import org.hibernate.cfg.MappingSettings;
import org.hibernate.internal.util.SerializationHelper;
import org.hibernate.type.SqlTypes;

import org.hibernate.testing.orm.junit.DomainModel;
import org.hibernate.testing.orm.junit.Jira;
import org.hibernate.testing.orm.junit.ServiceRegistry;
import org.hibernate.testing.orm.junit.SessionFactory;
import org.hibernate.testing.orm.junit.SessionFactoryScope;
import org.hibernate.testing.orm.junit.Setting;

import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import jakarta.persistence.Column;
import jakarta.persistence.Convert;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/// Tests conversions which require Java serialization, but are not known at startup,
/// when serialization is disallowed, which is the default.
///
/// @author Steve Ebersole
/// @see MappingSettings#JAVA_SERIALIZATION
@Jira("https://hibernate.atlassian.net/browse/HHH-21484")
@ServiceRegistry(settings = @Setting(name = MappingSettings.JAVA_SERIALIZATION, value = "disallow"))
@DomainModel(annotatedClasses = JavaSerializationConversionTest.Payment.class)
@SessionFactory
public class JavaSerializationConversionTest {

	@BeforeAll
	void createData(SessionFactoryScope scope) {
		scope.inTransaction( session -> {
			final var payment = new Payment();
			payment.id = 1L;
			payment.name = "first";
			payment.converted = new Amount( "1" );
			payment.typed = new Amount( "typed" );
			payment.json = new Amount( "2" );
			payment.content = SerializationHelper.serialize( new Amount( "3" ) );
			session.persist( payment );
		} );
	}

	@AfterAll
	void dropData(SessionFactoryScope scope) {
		scope.dropData();
	}

	@Test
	void javaTypeAvoidsSerializedStorage(SessionFactoryScope scope) {
		scope.inTransaction( session -> {
			assertThat( session.find( Payment.class, 1L ).typed ).isEqualTo( new Amount( "typed" ) );
			assertThat( session.createNativeQuery( "select typed_value from Payment where id=1", String.class )
					.getSingleResult() ).isEqualTo( "typed" );
		} );
	}

	@Test
	void testNativeQueryParameter(SessionFactoryScope scope) {
		assertDisallowed( Amount.class.getName(), () -> scope.inTransaction( session ->
				session.createNativeQuery( "select id from Payment where name = ?", Long.class )
						.setParameter( 1, new Amount( "1" ) )
						.getResultList() ) );
	}

	@Test
	void testHqlParameter(SessionFactoryScope scope) {
		assertDisallowed( Amount.class.getName(), () -> scope.inTransaction( session ->
				session.createSelectionQuery( "select p.id from Payment p where :amount is not null", Long.class )
						.setParameter( "amount", new Amount( "1" ) )
						.getResultList() ) );
	}

	@Test
	void testCriteriaLiteral(SessionFactoryScope scope) {
		assertDisallowed( Amount.class.getName(), () -> scope.inTransaction( session -> {
			final var builder = session.getCriteriaBuilder();
			final var query = builder.createQuery( Long.class );
			final var payment = query.from( Payment.class );
			query.select( payment.get( "id" ) );
			query.where( builder.equal( builder.literal( new Amount( "1" ) ), builder.literal( new Amount( "1" ) ) ) );
			session.createSelectionQuery( query ).getResultList();
		} ) );
	}

	@Test
	void testNativeQueryResult(SessionFactoryScope scope) {
		final int deserialized = Amount.DESERIALIZED.get();
		assertDisallowed( Amount.class.getName(), () -> scope.inTransaction( session ->
				session.createNativeQuery( "select content from Payment" )
						.addScalar( "content", Amount.class )
						.getResultList() ) );
		assertThat( Amount.DESERIALIZED ).hasValue( deserialized );
	}

	@Test
	void testInferredParameterTypes(SessionFactoryScope scope) {
		scope.inTransaction( session -> {
			assertThat( session.createSelectionQuery( "select p.id from Payment p where p.converted = :amount", Long.class )
					.setParameter( "amount", new Amount( "1" ) )
					.getResultList() ).containsExactly( 1L );
			assertThat( session.createMutationQuery( "update Payment p set p.json = :amount where p.id = 1" )
					.setParameter( "amount", new Amount( "4" ) )
					.executeUpdate() ).isEqualTo( 1 );
		} );
	}

	@Test
	void testUnaffectedAttributes(SessionFactoryScope scope) {
		scope.inTransaction( session -> {
			final var payment = new Payment();
			payment.id = 2L;
			payment.converted = new Amount( "5" );
			payment.json = new Amount( "6" );
			session.persist( payment );
		} );
		scope.inTransaction( session -> session.find( Payment.class, 2L ).json.text = "7" );
		scope.inTransaction( session -> {
			final var payment = session.find( Payment.class, 2L );
			assertThat( payment.converted ).isEqualTo( new Amount( "5" ) );
			assertThat( payment.json ).isEqualTo( new Amount( "7" ) );
			session.remove( payment );
		} );
	}

	private static void assertDisallowed(String typeName, Runnable action) {
		assertThatThrownBy( action::run )
				.hasStackTraceContaining( "Value of type '" + typeName + "' cannot be converted" )
				.hasStackTraceContaining( MappingSettings.JAVA_SERIALIZATION );
	}

	@Entity(name = "Payment")
	static class Payment {
		@Id
		Long id;
		String name;
		@Convert(converter = Amount.Converter.class)
		Amount converted;
		@JdbcTypeCode(SqlTypes.JSON)
		Amount json;
		byte[] content;
		@JavaType(AmountJavaType.class)
		@Column(name = "typed_value")
		Amount typed;
	}

	/// A relational text conversion which avoids Serializable fallback.
	public static class AmountJavaType extends AbstractClassJavaType<Amount> {
		public AmountJavaType() {
			super( Amount.class );
		}

		@Override
		public JdbcType getRecommendedJdbcType(JdbcTypeIndicators indicators) {
			return indicators.getJdbcType( SqlTypes.VARCHAR );
		}

		@Override
		public <X> X unwrap(Amount value, Class<X> type, WrapperOptions options) {
			if ( value == null ) {
				return null;
			}
			if ( type == String.class ) {
				return type.cast( value.text );
			}
			throw unknownUnwrap( type );
		}

		@Override
		public <X> Amount wrap(X value, WrapperOptions options) {
			if ( value == null ) {
				return null;
			}
			if ( value instanceof String text ) {
				return new Amount( text );
			}
			throw unknownWrap( value.getClass() );
		}
	}
}
