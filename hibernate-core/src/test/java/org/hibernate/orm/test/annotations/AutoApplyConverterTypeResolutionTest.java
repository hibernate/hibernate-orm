package org.hibernate.orm.test.annotations;

import java.lang.reflect.Proxy;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;

import jakarta.persistence.AttributeConverter;

import org.hibernate.boot.model.convert.internal.AttributeConverterManager;
import org.hibernate.boot.model.convert.internal.ConverterDescriptors;
import org.hibernate.boot.model.convert.spi.ConverterDescriptor;
import org.hibernate.models.spi.ClassDetails;
import org.hibernate.models.spi.MemberDetails;

import org.hibernate.testing.orm.junit.JiraKey;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;

@JiraKey("HHH-16129")
class AutoApplyConverterTypeResolutionTest {
	private final AttributeConverterManager manager = new AttributeConverterManager();

	@Test
	void resolveInheritedAttributeTypeOnce() throws Exception {
		final var count = new AtomicInteger();
		final var expected = registerConverters();
		assertSame( expected, manager.findAutoApplyConverterForAttribute( member( "value", count ), null ) );
		assertEquals( 1, count.get() );
	}

	@Test
	void resolveInheritedCollectionElementTypeOnce() throws Exception {
		final var count = new AtomicInteger();
		final var expected = registerConverters();
		assertSame( expected, manager.findAutoApplyConverterForCollectionElement( member( "elements", count ), null ) );
		assertEquals( 1, count.get() );
	}

	@Test
	void resolveInheritedMapKeyTypeOnce() throws Exception {
		final var count = new AtomicInteger();
		final var expected = registerConverters();
		assertSame( expected, manager.findAutoApplyConverterForMapKey( member( "map", count ), null ) );
		assertEquals( 1, count.get() );
	}

	private ConverterDescriptor<?,?> registerConverters() {
		final var matching = ConverterDescriptors.of( StringConverter.class, true, false );
		manager.addConverter( matching );
		manager.addConverter( ConverterDescriptors.of( IntegerConverter.class, true, false ) );
		manager.addConverter( ConverterDescriptors.of( LongConverter.class, true, false ) );
		return matching;
	}

	private static MemberDetails member(String name, AtomicInteger count) throws Exception {
		final var field = GenericFields.class.getDeclaredField( name );
		final var declaringType = (ClassDetails) Proxy.newProxyInstance(
				ClassDetails.class.getClassLoader(), new Class<?>[] { ClassDetails.class },
				(proxy, method, args) -> switch ( method.getName() ) {
					case "toJavaClass" -> StringFields.class;
					case "getName" -> StringFields.class.getName();
					default -> throw new UnsupportedOperationException( method.getName() );
				}
		);
		return (MemberDetails) Proxy.newProxyInstance(
				MemberDetails.class.getClassLoader(), new Class<?>[] { MemberDetails.class },
				(proxy, method, args) -> switch ( method.getName() ) {
					case "getDeclaringType" -> declaringType;
					case "getName" -> name;
					case "toJavaMember" -> {
						count.incrementAndGet();
						yield field;
					}
					case "getType" -> Proxy.newProxyInstance( method.getReturnType().getClassLoader(),
							new Class<?>[] { method.getReturnType() },
							(type, typeMethod, typeArgs) -> {
								if ( "getName".equals( typeMethod.getName() ) ) {
									return field.getType().getName();
								}
								throw new UnsupportedOperationException( typeMethod.getName() );
							} );
					default -> throw new UnsupportedOperationException( method.getName() );
				}
		);
	}

	static class GenericFields<T> {
		T value;
		List<T> elements;
		Map<T, Integer> map;
	}

	static class StringFields extends GenericFields<String> {
	}

	abstract static class ToStringConverter<T> implements AttributeConverter<T, String> {
		@Override
		public String convertToDatabaseColumn(T attribute) {
			return attribute == null ? null : attribute.toString();
		}

		@Override
		public T convertToEntityAttribute(String value) {
			throw new UnsupportedOperationException();
		}
	}

	static class StringConverter extends ToStringConverter<String> {
	}

	static class IntegerConverter extends ToStringConverter<Integer> {
	}

	static class LongConverter extends ToStringConverter<Long> {
	}
}
