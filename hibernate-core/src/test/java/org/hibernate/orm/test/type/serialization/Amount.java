package org.hibernate.orm.test.type.serialization;

import java.io.IOException;
import java.io.ObjectInputStream;
import java.io.Serializable;
import java.util.Objects;
import java.util.concurrent.atomic.AtomicInteger;

import jakarta.persistence.AttributeConverter;

/// A `Serializable` type which Hibernate does not know, and which counts deserialization.
///
/// @author Steve Ebersole
public class Amount implements Serializable {
	static final AtomicInteger DESERIALIZED = new AtomicInteger();

	public String text;

	public Amount() {
	}

	public Amount(String text) {
		this.text = text;
	}

	private void readObject(ObjectInputStream stream) throws IOException, ClassNotFoundException {
		DESERIALIZED.incrementAndGet();
		stream.defaultReadObject();
	}

	@Override
	public boolean equals(Object object) {
		return object instanceof Amount that && Objects.equals( text, that.text );
	}

	@Override
	public int hashCode() {
		return Objects.hashCode( text );
	}

	public static class Converter implements AttributeConverter<Amount, String> {
		@Override
		public String convertToDatabaseColumn(Amount amount) {
			return amount == null ? null : amount.text;
		}

		@Override
		public Amount convertToEntityAttribute(String text) {
			return text == null ? null : new Amount( text );
		}
	}
}
