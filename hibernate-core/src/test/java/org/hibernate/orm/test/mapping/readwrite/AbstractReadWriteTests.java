package org.hibernate.orm.test.mapping.readwrite;

import org.hibernate.mapping.BasicValue;
import org.hibernate.mapping.Column;
import org.hibernate.mapping.Property;
import org.hibernate.metamodel.mapping.EntityMappingType;
import org.hibernate.metamodel.mapping.internal.BasicAttributeMapping;
import org.hibernate.metamodel.mapping.transform.spi.SqlColumnValueTransformer;
import org.hibernate.sql.ast.spi.query.expression.ColumnReference;

import org.hibernate.testing.orm.junit.DomainModelScope;
import org.hibernate.testing.orm.junit.Jira;
import org.hibernate.testing.orm.junit.SessionFactory;
import org.hibernate.testing.orm.junit.SessionFactoryScope;
import org.junit.jupiter.api.Test;

import static org.hamcrest.MatcherAssert.assertThat;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.instanceOf;
import static org.hamcrest.Matchers.is;

@SessionFactory(useCollectingStatementObserver = true)
public abstract class AbstractReadWriteTests {
	@Test
	public void verifyModel(DomainModelScope scope) {
		scope.withHierarchy(
				ReadWriteEntity.class,
				(rootClass) -> {
					final Property property = rootClass.getProperty( "value" );
					final BasicValue valueMapping = (BasicValue) property.getValue();
					final Column column = (Column) valueMapping.getColumn();
					final String customRead = column.getCustomRead();
					assertThat( customRead, is( "conv * 1" ) );
				}
		);
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21491")
	public void test(SessionFactoryScope scope) {
		final EntityMappingType entityMapping = scope.getSessionFactory()
				.getRuntimeMetamodels()
				.getMappingMetamodel()
				.getEntityDescriptor( ReadWriteEntity.class );
		final BasicAttributeMapping attribute = (BasicAttributeMapping) entityMapping.findAttributeMapping( "value" );
		final var reference = new ColumnReference( "e", attribute );
		assertThat( reference.getValueTransformer(), instanceOf( SqlColumnValueTransformer.class ) );
		assertThat( reference.getQualifier(), is( "e" ) );
		assertThat( reference.getColumnExpression(), is( "conv" ) );

		final var observer = scope.getCollectingStatementObserver();
		observer.clear();
		scope.inSession( session -> session.createQuery( ReadWriteEntity.class, "from ReadWriteEntity" ).list() );
		assertThat( observer.getSqlQueries().get( 0 ), containsString( ".conv * 1" ) );
	}

	@Test
	public void testDisambiguity(SessionFactoryScope scope) {
		// more-or-less, make sure the read-fragment has its aliases handled.
		//
		// the double reference to the entity will mean we would have an
		// ambiguous reference to the underlying `conv` column

		scope.inTransaction(
				(session) -> {
					session.createQuery( "from ReadWriteEntity a, ReadWriteEntity b", Object[].class ).list();
				}
		);
	}
}
