package org.hibernate.processor.test.data.hhh21293;

import java.lang.reflect.ParameterizedType;
import java.lang.reflect.Type;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import jakarta.data.metamodel.Attribute;
import jakarta.data.metamodel.BasicAttribute;
import jakarta.data.metamodel.ComparableAttribute;
import org.hibernate.processor.test.util.CompilationDiagnostics;
import org.hibernate.processor.test.util.CompilationTest;
import org.hibernate.processor.test.util.TestForIssue;
import org.hibernate.processor.test.util.WithClasses;
import org.junit.jupiter.api.Test;

import static org.hibernate.processor.test.util.TestUtil.getMetaModelSourceAsString;
import static org.hibernate.processor.test.util.TestUtil.getMetamodelClassFor;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The Jakarta Data static metamodel keeps the type arguments of a parameterized basic attribute.
 */
@CompilationTest
@TestForIssue(jiraKey = "HHH-21293")
class GenericBasicAttributeTest {

	@Test
	@WithClasses(Book.class)
	void parameterizedBasicAttributesKeepTheirTypeArguments() throws Exception {
		assertAttribute( "tags", BasicAttribute.class, Book.class.getDeclaredField( "tags" ).getGenericType() );
		assertAttribute( "ratings", BasicAttribute.class, Book.class.getDeclaredField( "ratings" ).getGenericType() );
		assertAttributeType( "tags", List.class );
		assertAttributeType( "ratings", Map.class );

		final String source = getMetaModelSourceAsString( Book.class, true );
		assertTrue( source.contains(
				"BasicAttribute.of(Book.class, TAGS, (Class<List<String>>) (Class<?>) List.class);" ), source );
		assertTrue( source.contains(
				"BasicAttribute.of(Book.class, RATINGS, (Class<Map<String,Integer>>) (Class<?>) Map.class);" ), source );
		assertTrue( source.contains(
				"@SuppressWarnings(\"unchecked\")\n\tpublic static final BasicAttribute<Book, List<String>> tags" ), source );
	}

	@Test
	@WithClasses(Book.class)
	void nonParameterizedBasicAttributeIsUnchanged() throws Exception {
		assertAttribute( "code", ComparableAttribute.class, UUID.class );
		assertAttributeType( "code", UUID.class );

		final String source = getMetaModelSourceAsString( Book.class, true );
		assertTrue( source.contains( "ComparableAttribute.of(Book.class, CODE, UUID.class);" ), source );
		assertFalse( source.contains(
				"@SuppressWarnings(\"unchecked\")\n\tpublic static final ComparableAttribute<Book, UUID> code" ), source );
	}

	@Test
	@WithClasses(Book.class)
	void generatedMetamodelCompilesWithoutWarnings(CompilationDiagnostics diagnostics) {
		assertTrue( diagnostics.warningMessages().isEmpty(), () -> String.join( "\n", diagnostics.warningMessages() ) );
		assertFalse( getMetaModelSourceAsString( Book.class, true ).contains( "rawtypes" ) );
	}

	@Test
	@WithClasses({
			ClassifiedBook.class,
			org.hibernate.processor.test.data.hhh21293.other.Class.class,
			org.hibernate.processor.test.data.hhh21293.other.SuppressWarnings.class
	})
	void generatedCodeWorksWithUserTypesNamedLikeJavaLangTypes() throws Exception {
		final String source = getMetaModelSourceAsString( ClassifiedBook.class, true );
		assertTrue( source.contains( "(java.lang.Class<List<String>>) (java.lang.Class<?>) List.class" ), source );
		assertTrue( source.contains(
				"@java.lang.SuppressWarnings(\"unchecked\")\n\tpublic static final BasicAttribute<ClassifiedBook, List<String>> tags" ),
				source );
		final var field = getMetamodelClassFor( ClassifiedBook.class, true ).getDeclaredField( "tags" );
		final var parameterizedType = assertInstanceOf( ParameterizedType.class, field.getGenericType() );
		assertEquals( ClassifiedBook.class.getDeclaredField( "tags" ).getGenericType(),
				parameterizedType.getActualTypeArguments()[1] );
	}

	private static void assertAttribute(String fieldName, Class<?> expectedRawType, Type expectedValueType)
			throws NoSuchFieldException {
		final var field = getMetamodelClassFor( Book.class, true ).getDeclaredField( fieldName );
		final var parameterizedType = assertInstanceOf( ParameterizedType.class, field.getGenericType() );
		assertEquals( expectedRawType, parameterizedType.getRawType() );
		assertEquals( Book.class, parameterizedType.getActualTypeArguments()[0] );
		assertEquals( expectedValueType, parameterizedType.getActualTypeArguments()[1] );
	}

	private static void assertAttributeType(String fieldName, Class<?> expectedType) throws ReflectiveOperationException {
		final var field = getMetamodelClassFor( Book.class, true ).getDeclaredField( fieldName );
		final var attribute = assertInstanceOf( Attribute.class, field.get( null ) );
		assertEquals( fieldName, attribute.name() );
		assertEquals( expectedType, attribute.type() );
	}
}
