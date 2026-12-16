package org.hibernate.orm.test.mapping.cascade;

import java.util.Set;

import org.hibernate.boot.Metadata;
import org.hibernate.boot.pipeline.internal.source.MappingSources;
import org.hibernate.boot.registry.StandardServiceRegistry;
import org.hibernate.cascade.spi.CascadingAction;
import org.hibernate.cascade.spi.CascadingActions;
import org.hibernate.mapping.PersistentClass;
import org.hibernate.mapping.Property;
import org.hibernate.orm.test.boot.MetadataBuildingTestHelper;

import org.hibernate.testing.ServiceRegistryBuilder;
import org.hibernate.testing.orm.junit.BaseUnitTest;
import org.hibernate.testing.orm.junit.Jira;
import org.hibernate.testing.orm.junit.JiraKey;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Verifies that a default cascade declared in a {@code mapping.xml} document, either at the
 * {@code <entity-mappings>} root level or in {@code <persistence-unit-defaults>}, is applied
 * to associations which do not declare an explicit cascade and is added to any explicit
 * {@code <cascade/>}.
 * <p>
 * A root level default applies only to the document declaring it, while a persistence-unit
 * default applies to every document.
 */
@BaseUnitTest
@JiraKey( "HHH-21074" )
class XmlDefaultCascadeTest {

	private static final String NO_DEFAULT_CASCADE = "org/hibernate/orm/test/mapping/cascade/no-default-cascade.orm.xml";

	@Test
	void testEntityMappingsRootDefaultCascade() {
		final Metadata metadata = buildMetadata(
				"org/hibernate/orm/test/mapping/cascade/root-default-cascade.orm.xml"
		);
		verifyParent( metadata );

		// the root default-cascade does not leak into other documents
		// Holder is declared in no-default-cascade.orm.xml, which has no default-cascade
		// so the default cascade ("merge") defined in root-default-cascade.orm.xml is not applied to Holder.items
		final Property items = metadata.getEntityBinding( Holder.class.getName() ).getProperty( "items" );
		assertCascades( items, false, false, false );
	}

	@Test
	void testPersistenceUnitDefaultsDefaultCascade() {
		final Metadata metadata = buildMetadata(
				"org/hibernate/orm/test/mapping/cascade/pu-default-cascade.orm.xml"
		);
		verifyParent( metadata );

		// the persistence-unit default-cascade applies to every document
		// Holder is declared in no-default-cascade.orm.xml, which has no default-cascade
		// so the default cascade ("merge") defined in pu-default-cascade.orm.xml is applied to Holder.items
		final Property items = metadata.getEntityBinding( Holder.class.getName() ).getProperty( "items" );
		assertCascades( items, false, true, false );
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21074")
	void defaultsRetainTheirScopeWhenRegisteredLast() {
		for ( var unitDefault : new boolean[] { false, true } ) {
			final var resource = "org/hibernate/orm/test/mapping/cascade/"
					+ ( unitDefault ? "pu-default-cascade.orm.xml" : "root-default-cascade.orm.xml" );
			final var metadata = buildMetadata( resource, true );
			verifyParent( metadata );
			assertCascades( metadata.getEntityBinding( Holder.class.getName() ).getProperty( "items" ),
					false, unitDefault, false );
		}
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21074")
	void documentDefaultOverridesPersistenceUnitDefault() {
		for ( var reverse : new boolean[] { false, true } ) {
			try ( var registry = ServiceRegistryBuilder.buildServiceRegistry() ) {
				final var sources = new MappingSources();
				final var resources = new String[] {
						"pu-only-default-cascade.orm.xml",
						"root-default-cascade.orm.xml",
						"no-default-cascade.orm.xml"
				};
				for ( var index = 0; index < resources.length; index++ ) {
					sources.addMappingResource( "org/hibernate/orm/test/mapping/cascade/"
							+ resources[reverse ? resources.length - index - 1 : index] );
				}
				final var metadata = MetadataBuildingTestHelper.buildMetadata( registry, sources );
				verifyParent( metadata );
				assertCascades( metadata.getEntityBinding( Holder.class.getName() ).getProperty( "items" ),
						true, false, false );
			}
		}
	}

	private static Metadata buildMetadata(String resource) {
		return buildMetadata( resource, false );
	}

	private static Metadata buildMetadata(String resource, boolean reverse) {
		final StandardServiceRegistry ssr = ServiceRegistryBuilder.buildServiceRegistry();
		try {
			final var sources = new MappingSources()
					.addMappingResource( reverse ? NO_DEFAULT_CASCADE : resource )
					.addMappingResource( reverse ? resource : NO_DEFAULT_CASCADE );
			return MetadataBuildingTestHelper.buildMetadata( ssr, sources );
		}
		finally {
			ServiceRegistryBuilder.destroy( ssr );
		}
	}

	private static void verifyParent(Metadata metadata) {
		final PersistentClass parent = metadata.getEntityBinding( Parent.class.getName() );

		// no explicit cascade: only the default cascade ("merge")
		assertCascades( parent.getProperty( "children" ), false, true, false );

		// explicit cascade ("persist"): the default cascade ("merge") is added
		assertCascades( parent.getProperty( "others" ), true, true, false );

		// empty explicit cascade (<cascade/>): the default cascade ("merge") is added
		assertCascades( parent.getProperty( "unrelated" ), false, true, false );
	}

	private static void assertCascades(Property property, boolean isPersistCascade, boolean isMergeCascade, boolean isRemoveCascade) {
		assertCascade( property, CascadingActions.PERSIST, isPersistCascade );
		assertCascade( property, CascadingActions.MERGE, isMergeCascade );
		assertCascade( property, CascadingActions.REMOVE, isRemoveCascade );
	}

	private static void assertCascade(Property property, CascadingAction<?> action, boolean expected) {
		assertThat( property.getCascadeStyle().doCascade( action ) )
				.as( "%s cascade style %s, action %s", property.getName(), property.getCascadeStyle(), action )
				.isEqualTo( expected );
	}

	@SuppressWarnings("unused")
	public static class Parent {
		private Integer id;
		private Set<Child> children;
		private Set<Other> others;
		private Set<Unrelated> unrelated;
	}

	@SuppressWarnings("unused")
	public static class Child {
		private Integer id;
	}

	@SuppressWarnings("unused")
	public static class Other {
		private Integer id;
	}

	@SuppressWarnings("unused")
	public static class Unrelated {
		private Integer id;
	}

	@SuppressWarnings("unused")
	public static class Holder {
		private Integer id;
		private Set<Child> items;
	}
}
