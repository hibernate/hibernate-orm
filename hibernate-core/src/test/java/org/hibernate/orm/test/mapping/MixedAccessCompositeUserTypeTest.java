package org.hibernate.orm.test.mapping;

import java.io.Serializable;
import java.math.BigDecimal;
import java.util.Objects;

import jakarta.persistence.Access;
import jakarta.persistence.AccessType;
import jakarta.persistence.AttributeOverride;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

import org.hibernate.annotations.CompositeType;
import org.hibernate.metamodel.spi.ValueAccess;
import org.hibernate.usertype.CompositeUserType;

import org.hibernate.testing.orm.junit.DomainModel;
import org.hibernate.testing.orm.junit.SessionFactory;
import org.hibernate.testing.orm.junit.SessionFactoryScope;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;

@DomainModel(annotatedClasses = { MixedAccessCompositeUserTypeTest.Purchase.class, MixedAccessCompositeUserTypeTest.FieldReference.class, MixedAccessCompositeUserTypeTest.ExplicitPropertyReference.class })
@SessionFactory
class MixedAccessCompositeUserTypeTest {
	@Test
	void persistsAndLoadsBothAccessStrategies(SessionFactoryScope scope) {
		final Amount amount = new Amount( new BigDecimal( "12.34" ), "EUR" );
		final Amount fee = new Amount( new BigDecimal( "5.67" ), "USD" );
		scope.inTransaction( session -> {
			final Purchase purchase = new Purchase();
			purchase.setId( 1L );
			purchase.setAmount( amount );
			purchase.setFee( fee );
			session.persist( purchase );
			final FieldReference reference = new FieldReference();
			reference.id = 1L;
			reference.amount = amount;
			session.persist( reference );
			final ExplicitPropertyReference explicit = new ExplicitPropertyReference();
			explicit.setId( 1L );
			explicit.setAmount( fee );
			session.persist( explicit );
		} );
		scope.inTransaction( session -> {
			final Purchase purchase = session.find( Purchase.class, 1L );
			assertEquals( amount, purchase.getAmount() );
			assertEquals( fee, purchase.getFee() );
			assertEquals( amount, session.find( FieldReference.class, 1L ).amount );
			assertEquals( fee, session.find( ExplicitPropertyReference.class, 1L ).getAmount() );
			assertEquals( "EUR", session.createQuery( "select p.amount.currency from MixedAccessPurchase p", String.class ).getSingleResult() );
			assertEquals( new BigDecimal( "5.67" ), session.createQuery( "select p.fee.value from MixedAccessPurchase p", BigDecimal.class ).getSingleResult() );
			assertEquals( "USD", session.createQuery( "select p.amount.currency from ExplicitPropertyReference p", String.class ).getSingleResult() );
		} );
	}

	@Entity(name = "MixedAccessPurchase")
	@Table(name = "mixed_access_purchase")
	public static class Purchase {
		private Long id;
		private Amount amount;
		private Amount fee;

		@Id
		public Long getId() {
			return id;
		}

		public void setId(Long id) {
			this.id = id;
		}

		@CompositeType(AmountType.class)
		@AttributeOverride(name = "value", column = @Column(name = "amount_value"))
		@AttributeOverride(name = "currency", column = @Column(name = "amount_currency"))
		public Amount getAmount() {
			return amount;
		}

		public void setAmount(Amount amount) {
			this.amount = amount;
		}

		@CompositeType(AmountType.class)
		@AttributeOverride(name = "value", column = @Column(name = "fee_value"))
		@AttributeOverride(name = "currency", column = @Column(name = "fee_currency"))
		public Amount getFee() {
			return fee;
		}

		public void setFee(Amount fee) {
			this.fee = fee;
		}
	}

	@Entity(name = "MixedAccessFieldReference")
	public static class FieldReference {
		@Id
		Long id;
		@CompositeType(AmountType.class)
		@AttributeOverride(name = "value", column = @Column(name = "reference_value"))
		@AttributeOverride(name = "currency", column = @Column(name = "reference_currency"))
		Amount amount;
	}

	@Entity(name = "ExplicitPropertyReference")
	public static class ExplicitPropertyReference {
		private Long id;
		private Amount amount;

		@Id
		public Long getId() {
			return id;
		}

		public void setId(Long id) {
			this.id = id;
		}

		@CompositeType(PropertyAmountType.class)
		@AttributeOverride(name = "value", column = @Column(name = "explicit_value"))
		@AttributeOverride(name = "currency", column = @Column(name = "explicit_currency"))
		public Amount getAmount() {
			return amount;
		}

		public void setAmount(Amount amount) {
			this.amount = amount;
		}
	}

	public static class PropertyAmountType extends AmountType {
		@Override
		public Class<?> embeddable() {
			return PropertyAmountEmbeddable.class;
		}

		@Access(AccessType.PROPERTY)
		public static class PropertyAmountEmbeddable {
			private String currency;
			private BigDecimal value;

			public String getCurrency() {
				return currency;
			}

			public BigDecimal getValue() {
				return value;
			}
		}
	}

	public record Amount(BigDecimal value, String currency) implements Serializable {
	}

	public static class AmountType implements CompositeUserType<Amount> {
		public static class AmountEmbeddable {
			private String currency;
			private BigDecimal value;
		}

		@Override
		public Object getPropertyValue(Amount component, int property) {
			return switch ( property ) {
				case 0 -> component.currency();
				case 1 -> component.value();
				default -> throw new IllegalArgumentException( "Invalid property index: " + property );
			};
		}

		@Override
		public Amount instantiate(ValueAccess values) {
			final String currency = values.getValue( 0, String.class );
			final BigDecimal value = values.getValue( 1, BigDecimal.class );
			return currency == null && value == null ? null : new Amount( value, currency );
		}

		@Override
		public Class<?> embeddable() {
			return AmountEmbeddable.class;
		}

		@Override
		public Class<Amount> returnedClass() {
			return Amount.class;
		}

		@Override
		public boolean equals(Amount x, Amount y) {
			return Objects.equals( x, y );
		}

		@Override
		public int hashCode(Amount value) {
			return Objects.hashCode( value );
		}

		@Override
		public Amount deepCopy(Amount value) {
			return value;
		}

		@Override
		public boolean isMutable() {
			return false;
		}

		@Override
		public Serializable disassemble(Amount value) {
			return value;
		}

		@Override
		public Amount assemble(Serializable cached, Object owner) {
			return (Amount) cached;
		}

		@Override
		public Amount replace(Amount detached, Amount managed, Object owner) {
			return detached;
		}
	}
}
