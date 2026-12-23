package org.hibernate.orm.test.filter;

import org.hibernate.testing.orm.junit.SessionFactoryUtil;

import org.hibernate.boot.pipeline.internal.MetadataBuildingHelper;
import org.hibernate.boot.pipeline.internal.source.MappingSources;

import java.util.Set;

import org.hibernate.MappingException;
import org.hibernate.annotations.Filter;
import org.hibernate.annotations.FilterDef;
import org.hibernate.annotations.ParamDef;
import org.hibernate.testing.orm.junit.Jira;
import org.hibernate.testing.orm.junit.JiraKey;
import org.hibernate.testing.orm.junit.ServiceRegistry;
import org.hibernate.testing.orm.junit.ServiceRegistryScope;

import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.ManyToMany;
import jakarta.persistence.OneToMany;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.assertThrows;

@ServiceRegistry
@JiraKey("HHH-21135")
class UndefinedFilterTest {

	@ParameterizedTest
	@ValueSource(classes = { FilteredEntity.class, OneToManyOwner.class, ManyToManyOwner.class })
	void undefinedFilter(Class<?> filteredType, ServiceRegistryScope scope) {
		final var metadata = MetadataBuildingHelper.buildMetadata( scope.getRegistry(), new MappingSources().addManagedClass( filteredType ).addManagedClass( Item.class ) );
		final var failure = assertThrows( MappingException.class, () -> {
			try ( var factory = SessionFactoryUtil.buildSessionFactory( metadata ) ) {
				// An explicit condition does not replace the filter definition.
			}
		} );
		assertThat( failure ).hasMessageContaining( filteredType.getName() )
				.hasMessageContaining( "undefined filter named 'noSuchFilter'" );
	}

	@ParameterizedTest
	@ValueSource(classes = { NoParameters.class, ParameterPrefix.class })
	@Jira("https://hibernate.atlassian.net/browse/HHH-21522")
	void undeclaredParameter(Class<?> filteredType, ServiceRegistryScope scope) {
		final var metadata = MetadataBuildingHelper.buildMetadata( scope.getRegistry(), new MappingSources().addManagedClass( filteredType ) );
		final var failure = assertThrows( MappingException.class, () -> {
			try ( var factory = SessionFactoryUtil.buildSessionFactory( metadata ) ) {
				// The condition must be checked before any query is executed.
			}
		} );
		assertThat( failure ).hasMessageContaining( "'byId'" )
				.hasMessageContaining( "undeclared parameter 'param'" );
	}

	@ParameterizedTest
	@ValueSource(classes = { DottedParameter.class, HyphenatedParameter.class })
	@Jira("https://hibernate.atlassian.net/browse/HHH-21522")
	void invalidParameterName(Class<?> filteredType, ServiceRegistryScope scope) {
		final var failure = assertThrows( MappingException.class, () ->
				MetadataBuildingHelper.buildMetadata( scope.getRegistry(), new MappingSources().addManagedClass( filteredType ) )
		);
		final var name = filteredType.getAnnotation( FilterDef.class ).parameters()[0].name();
		assertThat( failure ).hasMessageContaining( "'byId'" )
				.hasMessageContaining( "'" + name + "'" )
				.hasMessageContaining( "JPQL identifier" );
	}

	@Entity(name = "NoParameters")
	@FilterDef(name = "byId", defaultCondition = "id = :param")
	@Filter(name = "byId")
	static class NoParameters {
		@Id
		Long id;
	}

	@Entity(name = "ParameterPrefix")
	@FilterDef(name = "byId", parameters = @ParamDef(name = "p", type = Long.class))
	@Filter(name = "byId", condition = "id = :param")
	static class ParameterPrefix {
		@Id
		Long id;
	}

	@Entity(name = "DottedParameter")
	@FilterDef(name = "byId", parameters = @ParamDef(name = "user.code", type = Long.class))
	static class DottedParameter {
		@Id
		Long id;
	}

	@Entity(name = "HyphenatedParameter")
	@FilterDef(name = "byId", parameters = @ParamDef(name = "user-code", type = Long.class))
	static class HyphenatedParameter {
		@Id
		Long id;
	}

	@Entity(name = "FilteredEntity")
	@Filter(name = "noSuchFilter", condition = "id > 0")
	static class FilteredEntity {
		@Id
		Long id;
	}

	@Entity(name = "OneToManyOwner")
	static class OneToManyOwner {
		@Id
		Long id;
		@OneToMany
		@JoinColumn(name = "owner_id")
		@Filter(name = "noSuchFilter", condition = "id > 0")
		Set<Item> items;
	}

	@Entity(name = "ManyToManyOwner")
	static class ManyToManyOwner {
		@Id
		Long id;
		@ManyToMany
		@Filter(name = "noSuchFilter", condition = "id > 0")
		Set<Item> items;
	}

	@Entity(name = "FilterItem")
	static class Item {
		@Id
		Long id;
	}
}
