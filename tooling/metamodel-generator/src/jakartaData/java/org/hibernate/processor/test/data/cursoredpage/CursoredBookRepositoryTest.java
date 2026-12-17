package org.hibernate.processor.test.data.cursoredpage;

import org.hibernate.processor.test.data.namedquery.Author;
import org.hibernate.processor.test.data.namedquery.Book;
import org.hibernate.processor.test.util.CompilationTest;
import org.hibernate.processor.test.util.WithClasses;
import org.junit.jupiter.api.Test;

import static org.hibernate.processor.test.util.TestUtil.assertMetamodelClassGeneratedFor;
import static org.hibernate.processor.test.util.TestUtil.getMetaModelSourceAsString;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

@CompilationTest
class CursoredBookRepositoryTest {
	@Test
	@WithClasses({ Book.class, Author.class, CursoredBookRepository.class })
	void test() {
		assertMetamodelClassGeneratedFor( CursoredBookRepository.class, true );
		final String source = getMetaModelSourceAsString( CursoredBookRepository.class, true );
		System.out.println( source );
		assertTrue( source.contains( "import java.util.List" ) );
		assertFalse( source.contains( "pageRequest.page()" ), source );
		assertTrue( source.contains( "pageRequest.pageNumber()" ), source );
	}
}
