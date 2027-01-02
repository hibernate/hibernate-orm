package org.hibernate.processor.test.data.innerclass;

import org.hibernate.processor.test.util.CompilationTest;
import org.hibernate.processor.test.util.TestForIssue;
import org.hibernate.processor.test.util.WithClasses;
import org.junit.jupiter.api.Test;

import static org.hibernate.processor.test.util.TestUtil.assertMetamodelClassGeneratedFor;
import static org.hibernate.processor.test.util.TestUtil.getMetamodelClassFor;
import static org.junit.jupiter.api.Assertions.assertNotNull;

@CompilationTest
@TestForIssue(jiraKey = "HHH-21569")
class NestedRepositoryOrderByTest {

	@Test
	@WithClasses(value = {}, sources = "org.hibernate.processor.test.data.innerclass.OrderedBook")
	void orderByMetamodelOfEnclosingEntity() throws Exception {
		assertMetamodelClassGeneratedFor( "org.hibernate.processor.test.data.innerclass.OrderedBook" );
		final var loader =
				getMetamodelClassFor( "org.hibernate.processor.test.data.innerclass.OrderedBook" ).getClassLoader();
		assertNotNull(
				loader.loadClass( "org.hibernate.processor.test.data.innerclass._OrderedBook$_Repo" )
						.getMethod( "all" ) );
	}

	@Test
	@WithClasses(value = {}, sources = "org.hibernate.processor.test.data.innerclass.OrderedBookHolder")
	void orderByMetamodelOfNestedEnclosingEntity() throws Exception {
		assertMetamodelClassGeneratedFor( "org.hibernate.processor.test.data.innerclass.OrderedBookHolder" );
		final var loader =
				getMetamodelClassFor( "org.hibernate.processor.test.data.innerclass.OrderedBookHolder" ).getClassLoader();
		assertNotNull(
				loader.loadClass( "org.hibernate.processor.test.data.innerclass._OrderedBookHolder$_Novel$_Repo" )
						.getMethod( "all" ) );
	}
}
