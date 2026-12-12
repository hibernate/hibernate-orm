package org.hibernate.orm.test.metamodel.representation.resolver;

import org.hibernate.mapping.Component;

import org.hibernate.testing.orm.junit.DomainModel;
import org.hibernate.testing.orm.junit.DomainModelScope;
import org.hibernate.testing.orm.junit.JiraKey;
import org.junit.jupiter.api.Test;

import static org.hamcrest.MatcherAssert.assertThat;
import static org.hamcrest.Matchers.equalTo;
import static org.hamcrest.Matchers.nullValue;

/**
 * A dynamic {@code mapping.xml} embeddable with no declaration binds, and keeps the bootstrap default.
 */
@JiraKey("HHH-20967")
@DomainModel(xmlMappings = "org/hibernate/orm/test/metamodel/representation/resolver/dynamic.orm.xml")
public class DynamicEmbeddableRepresentationResolverTests {
	@Test
	public void dynamicEmbeddableWithoutDeclarationUsesTheDefault(DomainModelScope scope) {
		final var name = (Component) scope.getDomainModel().getEntityBinding( "DynamicOwner" )
				.getProperty( "name" ).getValue();
		assertThat( name.getComponentClassName(), equalTo( "DynamicName" ) );
		assertThat( name.getRepresentationResolver(), nullValue() );
	}
}
