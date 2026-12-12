package org.hibernate.orm.test.mapping.encrypted;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDateTime;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;

import org.hibernate.annotations.Encrypted;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.cfg.AvailableSettings;
import org.hibernate.testing.orm.junit.DialectFeatureChecks;
import org.hibernate.testing.orm.junit.DomainModel;
import org.hibernate.testing.orm.junit.Jira;
import org.hibernate.testing.orm.junit.RequiresDialectFeature;
import org.hibernate.testing.orm.junit.ServiceRegistry;
import org.hibernate.testing.orm.junit.SessionFactory;
import org.hibernate.testing.orm.junit.SessionFactoryScope;
import org.hibernate.testing.orm.junit.Setting;
import org.hibernate.type.SqlTypes;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

@RequiresDialectFeature(feature = DialectFeatureChecks.SupportsEncryption.class)
@ServiceRegistry(settings = @Setting(name = AvailableSettings.ENCRYPTION_KEY, value = EncryptedAttributeTest.KEY))
@DomainModel(annotatedClasses = EncryptedInsertParameterTest.Payment.class)
@SessionFactory
@Jira("https://hibernate.atlassian.net/browse/HHH-21358")
class EncryptedInsertParameterTest {
	@BeforeAll
	void prepare(SessionFactoryScope scope) {
		EncryptionTestSupport.prepare( scope );
	}

	@AfterEach
	void cleanup(SessionFactoryScope scope) {
		scope.dropData();
	}

	@Test
	void amountAndCode(SessionFactoryScope scope) {
		final var amount = new BigDecimal( "123.456789" );
		scope.inTransaction( session -> session.createMutationQuery(
				"insert into Payment (id, note, amount, code) select 1, :note, :amount, :code"
		).setParameter( "note", "first" ).setParameter( "amount", amount ).setParameter( "code", "0123456789" ).executeUpdate() );
		scope.inSession( session -> {
			final var payment = session.find( Payment.class, 1 );
			assertThat( payment.note ).isEqualTo( "first" );
			assertThat( payment.amount ).isEqualByComparingTo( amount );
			assertThat( payment.code ).isEqualTo( "0123456789" );
		} );
	}

	@Test
	void timestamps(SessionFactoryScope scope) {
		final var created = LocalDateTime.parse( "2026-03-04T12:34:56" );
		final var paid = Instant.parse( "2026-03-04T12:35:06Z" );
		scope.inTransaction( session -> session.createMutationQuery(
				"insert into Payment (id, note, created, paid) select 1, :note, :created, :paid"
		).setParameter( "note", "second" ).setParameter( "created", created ).setParameter( "paid", paid ).executeUpdate() );
		scope.inSession( session -> {
			final var payment = session.find( Payment.class, 1 );
			assertThat( payment.created ).isEqualTo( created );
			assertThat( payment.paid ).isEqualTo( paid );
		} );
	}

	@Entity(name = "Payment")
	static class Payment {
		@Id int id;
		@Encrypted String note;
		@Column(precision = 18, scale = 6) BigDecimal amount;
		@JdbcTypeCode(SqlTypes.CHAR)
		@Column(length = 10) String code;
		LocalDateTime created;
		Instant paid;
	}
}
