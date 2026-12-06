package org.hibernate.processor.test.data.javalangcollision;

import org.hibernate.processor.HibernateProcessor;
import org.hibernate.processor.test.util.CompilationTest;
import org.hibernate.processor.test.util.TestForIssue;
import org.hibernate.processor.test.util.WithClasses;
import org.hibernate.processor.test.util.WithProcessorOption;
import org.junit.jupiter.api.Test;

import static org.hibernate.processor.test.util.TestUtil.getMetaModelSourceAsString;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The classes {@link String}, {@link Object}, {@link Integer}, {@link Void},
 * {@link Comparable}, {@link Override}, {@link SafeVarargs}, and
 * {@link SuppressWarnings} of this package shadow the types of the same name
 * in {@code java.lang}, so the generated code compiles only if it refers to
 * the types in {@code java.lang} by their qualified names.
 */
@CompilationTest
class JavaLangNameCollisionTest {
	@Test
	@TestForIssue(jiraKey = "HHH-21370")
	@WithClasses({
			Book.class, Dao.class, Library.class, ReactiveLibrary.class,
			String.class, Object.class, Integer.class, Void.class, Comparable.class,
			Override.class, SafeVarargs.class, SuppressWarnings.class
	})
	@WithProcessorOption(key = HibernateProcessor.ADD_SUPPRESS_WARNINGS_ANNOTATION, value = "true")
	void generatesCompilableCodeForTypesShadowingJavaLang() {
		final var metamodel = getMetaModelSourceAsString( Book.class );
		assertTrue( metamodel.contains( "@java.lang.SuppressWarnings({" ) );
		assertTrue( metamodel.contains( "public static final java.lang.String PAGES = \"pages\";" ) );
		assertTrue( metamodel.contains( "NumericAttribute<Book, java.lang.Integer> pages;" ) );
		assertTrue( metamodel.contains( "TypedQueryReference<java.lang.Object[]>" ) );

		final var dataMetamodel = getMetaModelSourceAsString( Book.class, true );
		assertTrue( dataMetamodel.contains( "public static final java.lang.String PAGES = \"pages\";" ) );
		assertTrue( dataMetamodel.contains( "NumericAttribute<Book, java.lang.Integer> pages = " ) );

		final var dao = getMetaModelSourceAsString( Dao.class, true );
		assertTrue( dao.contains( "@java.lang.Override" ) );
		assertTrue( dao.contains( "@java.lang.SafeVarargs" ) );
		assertTrue( dao.contains( "static final java.lang.String BOOKS_BY_TITLE_" ) );
		assertTrue( dao.contains( "((java.lang.Object) isbn," ) );
		assertTrue( dao.contains( "new HashMap<java.lang.String, java.lang.Object>()" ) );
		assertTrue( dao.contains( ".in((java.lang.Object[]) isbn)" ) );

		final var library = getMetaModelSourceAsString( Library.class, true );
		assertTrue( library.contains( "@java.lang.Override" ) );
		assertTrue( library.contains( "@java.lang.SafeVarargs" ) );
		assertTrue( library.contains( "@java.lang.SuppressWarnings(\"unchecked\")" ) );
		assertTrue( library.contains( "(List<java.lang.Comparable<?>>) _cursor.elements()" ) );

		final var reactiveLibrary = getMetaModelSourceAsString( ReactiveLibrary.class, true );
		assertTrue( reactiveLibrary.contains( "public Uni<java.lang.Void> insert(" ) );
		assertTrue( reactiveLibrary.contains( "insertAll((java.lang.Object[]) books)" ) );
	}
}
