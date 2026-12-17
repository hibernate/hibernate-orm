package org.hibernate.temporal.audit;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;

import jakarta.persistence.CollectionTable;
import jakarta.persistence.ElementCollection;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.OneToMany;
import org.hibernate.annotations.Audited;
import org.hibernate.mapping.Column;
import org.hibernate.mapping.Table;
import org.hibernate.testing.orm.junit.DomainModel;
import org.hibernate.testing.orm.junit.DomainModelScope;
import org.hibernate.testing.orm.junit.Jira;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNotSame;

@DomainModel(annotatedClasses = {
		AuditCollectionTableMappingTest.Owner.class,
		AuditCollectionTableMappingTest.PlainOwner.class,
		AuditCollectionTableMappingTest.Department.class,
		AuditCollectionTableMappingTest.Employee.class
})
class AuditCollectionTableMappingTest {
	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-20698")
	void namesAuditTableForUnidirectionalOneToManyWithoutJoinColumn(DomainModelScope scope) {
		assertThat( scope.getDomainModel().collectTableMappings() )
				.extracting( Table::getName )
				.contains( "my_custom_employees_audited" );
		var collection = scope.getDomainModel().getCollectionBinding( Department.class.getName() + ".employees" );
		assertThat( collection.getAuxiliaryTable() ).isNotNull();
		assertThat( collection.getAuxiliaryTable().getName() ).isEqualTo( "my_custom_employees_audited" );
	}

	@Entity(name = "Department")
	@Audited
	static class Department {
		@Id
		long id;
		String name;
		@OneToMany
		@Audited.CollectionTable(name = "my_custom_employees_audited")
		List<Employee> employees = new ArrayList<>();
	}

	@Entity(name = "Employee")
	@Audited
	static class Employee {
		@Id
		long id;
		String name;
	}

	@Test
	void keepsEntityAuditTableSeparate(DomainModelScope scope) {
		final var table = scope.getDomainModel()
				.getEntityBinding( Owner.class.getName() )
				.getAuxiliaryTable();
		assertNotNull( table );
		assertEquals( "owner_log", table.getName() );
		assertThat( table.getColumns() )
				.extracting( Column::getName )
				.containsExactlyInAnyOrder( "id", "REV", "REVTYPE" );
	}

	@Test
	void inheritsAuditNamespace(DomainModelScope scope) {
		assertTable( scope, Owner.class, "defaults", "default_tags_AUD", "audit_schema", "audit_catalog" );
		assertTable( scope, Owner.class, "named", "named_tags_log", "audit_schema", "audit_catalog" );
		assertTable( scope, Owner.class, "blank", "blank_tags_AUD", "audit_schema", "audit_catalog" );
	}

	@Test
	void overridesSchemaAndCatalogIndependently(DomainModelScope scope) {
		assertTable( scope, Owner.class, "custom", "custom_tags_log", "custom_schema", "custom_catalog" );
		assertTable( scope, Owner.class, "schemaOnly", "schema_tags_log", "custom_schema", "audit_catalog" );
		assertTable( scope, Owner.class, "catalogOnly", "catalog_tags_log", "audit_schema", "custom_catalog" );
	}

	@Test
	void fallsBackToCollectionNamespace(DomainModelScope scope) {
		assertTable( scope, PlainOwner.class, "defaults", "plain_tags_AUD", "live_schema", "live_catalog" );
		assertTable( scope, PlainOwner.class, "named", "plain_named_tags_log", "live_schema", "live_catalog" );
	}

	private static void assertTable(
			DomainModelScope scope, Class<?> owner, String attribute, String name, String schema, String catalog) {
		final var table = scope.getDomainModel()
				.getCollectionBinding( owner.getName() + "." + attribute )
				.getAuxiliaryTable();
		assertNotNull( table );
		assertNotSame( scope.getDomainModel().getEntityBinding( owner.getName() ).getAuxiliaryTable(), table );
		assertEquals( name, table.getName() );
		assertEquals( schema, table.getSchema() );
		assertEquals( catalog, table.getCatalog() );
	}

	@Entity(name = "NamespaceOwner")
	@Audited
	@Audited.Table(name = "owner_log", schema = "audit_schema", catalog = "audit_catalog")
	static class Owner {
		@Id
		Long id;

		@ElementCollection
		@CollectionTable(name = "default_tags", schema = "live_schema", catalog = "live_catalog")
		Set<String> defaults;

		@ElementCollection
		@CollectionTable(name = "named_tags", schema = "live_schema", catalog = "live_catalog")
		@Audited.CollectionTable(name = "named_tags_log")
		Set<String> named;

		@ElementCollection
		@CollectionTable(name = "blank_tags", schema = "live_schema", catalog = "live_catalog")
		@Audited.CollectionTable(name = "", schema = " ", catalog = " ")
		Set<String> blank;

		@ElementCollection
		@CollectionTable(name = "custom_tags", schema = "live_schema", catalog = "live_catalog")
		@Audited.CollectionTable(name = "custom_tags_log", schema = "custom_schema", catalog = "custom_catalog")
		Set<String> custom;

		@ElementCollection
		@CollectionTable(name = "schema_tags", schema = "live_schema", catalog = "live_catalog")
		@Audited.CollectionTable(name = "schema_tags_log", schema = "custom_schema")
		Set<String> schemaOnly;

		@ElementCollection
		@CollectionTable(name = "catalog_tags", schema = "live_schema", catalog = "live_catalog")
		@Audited.CollectionTable(name = "catalog_tags_log", catalog = "custom_catalog")
		Set<String> catalogOnly;
	}

	@Entity(name = "PlainNamespaceOwner")
	@Audited
	static class PlainOwner {
		@Id
		Long id;

		@ElementCollection
		@CollectionTable(name = "plain_tags", schema = "live_schema", catalog = "live_catalog")
		Set<String> defaults;

		@ElementCollection
		@CollectionTable(name = "plain_named_tags", schema = "live_schema", catalog = "live_catalog")
		@Audited.CollectionTable(name = "plain_named_tags_log")
		Set<String> named;
	}
}
