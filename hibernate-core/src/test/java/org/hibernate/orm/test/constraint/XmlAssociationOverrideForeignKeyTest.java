package org.hibernate.orm.test.constraint;

import java.io.ByteArrayInputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

import org.hibernate.Session;
import org.hibernate.boot.MetadataSources;
import org.hibernate.boot.registry.StandardServiceRegistryBuilder;
import org.hibernate.dialect.H2Dialect;

import org.hibernate.testing.orm.junit.JiraKey;
import org.hibernate.testing.orm.junit.RequiresDialect;
import org.junit.jupiter.api.Test;

import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.MappedSuperclass;
import jakarta.persistence.OneToOne;
import jakarta.persistence.PrimaryKeyJoinColumn;
import jakarta.persistence.Table;

import static org.assertj.core.api.Assertions.assertThat;

@JiraKey("HHH-20763")
@RequiresDialect(H2Dialect.class)
class XmlAssociationOverrideForeignKeyTest {
	@Test
	void absentForeignKeyUsesConfiguredDefault() {
		final String mapping = """
				<entity-mappings xmlns="https://www.hibernate.org/xsd/orm/mapping" version="8.0">
					<entity class="%s">
						<association-override name="target">
							<join-column name="id"/>
						</association-override>
					</entity>
					<entity class="%s">
						<association-override name="target">
							<join-column name="id"/>
							<foreign-key constraint-mode="CONSTRAINT"/>
						</association-override>
					</entity>
					<entity class="%s">
						<association-override name="target">
							<join-column name="id">
								<foreign-key name="fk_xml_override"/>
							</join-column>
						</association-override>
					</entity>
				</entity-mappings>
				""".formatted( Omitted.class.getName(), Explicit.class.getName(), Named.class.getName() );

		try (var registry = new StandardServiceRegistryBuilder()
				.applySetting( "hibernate.hbm2ddl.default_constraint_mode", "NO_CONSTRAINT" )
				.applySetting( "hibernate.hbm2ddl.auto", "create-drop" )
				.build();
				var factory = new MetadataSources( registry )
						.addAnnotatedClass( Target.class )
						.addAnnotatedClass( Omitted.class )
						.addAnnotatedClass( Explicit.class )
						.addAnnotatedClass( Named.class )
						.addInputStream( new ByteArrayInputStream( mapping.getBytes( StandardCharsets.UTF_8 ) ) )
						.buildMetadata().buildSessionFactory();
				var session = factory.openSession()) {
			assertThat( importedKeys( session, "xml_fk_explicit" ) ).hasSize( 1 );
			assertThat( importedKeys( session, "xml_fk_named" ) ).containsExactly( "fk_xml_override" );
			assertThat( importedKeys( session, "xml_fk_omitted" ) ).isEmpty();
		}
	}

	private static List<String> importedKeys(Session session, String tableName) {
		return session.doReturningWork( connection -> {
			final var metadata = connection.getMetaData();
			final String catalog = connection.getCatalog();
			final String schema = connection.getSchema();
			final String table = metadata.storesUpperCaseIdentifiers()
					? tableName.toUpperCase( Locale.ROOT ) : tableName;
			try (var tables = metadata.getTables( catalog, schema, table, null )) {
				assertThat( tables.next() ).as( "table %s exists", table ).isTrue();
			}
			final List<String> keys = new ArrayList<>();
			try (var rows = metadata.getImportedKeys( catalog, schema, table )) {
				while ( rows.next() ) {
					keys.add( rows.getString( "FK_NAME" ).toLowerCase( Locale.ROOT ) );
				}
			}
			return keys;
		} );
	}

	@Entity(name = "XmlOverrideForeignKeyTarget")
	@Table(name = "xml_fk_target")
	static class Target {
		@Id
		Integer id;
	}

	@MappedSuperclass
	static class InheritedAssociation {
		@Id
		Integer id;

		@OneToOne(optional = false)
		@PrimaryKeyJoinColumn
		Target target;
	}

	@Entity(name = "XmlOmittedForeignKey")
	@Table(name = "xml_fk_omitted")
	static class Omitted extends InheritedAssociation {
	}

	@Entity(name = "XmlExplicitForeignKey")
	@Table(name = "xml_fk_explicit")
	static class Explicit extends InheritedAssociation {
	}

	@Entity(name = "XmlNamedForeignKey")
	@Table(name = "xml_fk_named")
	static class Named extends InheritedAssociation {
	}
}
