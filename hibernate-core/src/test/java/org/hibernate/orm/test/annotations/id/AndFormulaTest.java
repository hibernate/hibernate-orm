package org.hibernate.orm.test.annotations.id;

import org.hibernate.annotations.Formula;
import org.hibernate.boot.MetadataSources;
import org.hibernate.boot.model.internal.CannotForceNonNullableException;
import org.hibernate.boot.registry.StandardServiceRegistry;
import org.hibernate.boot.registry.StandardServiceRegistryBuilder;

import org.hibernate.testing.orm.junit.BaseUnitTest;
import org.hibernate.testing.orm.junit.Jira;
import org.hibernate.testing.orm.junit.ServiceRegistry;
import org.hibernate.testing.util.ServiceRegistryUtil;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import jakarta.persistence.Basic;
import jakarta.persistence.Embeddable;
import jakarta.persistence.EmbeddedId;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Version;

import static org.hamcrest.CoreMatchers.startsWith;
import static org.hamcrest.MatcherAssert.assertThat;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.fail;

/**
 * Originally developed for HHH-9807 - better error message on combination of {@code @Id} + {@code @Formula}
 *
 * @author Steve Ebersole
 */
@ServiceRegistry
@BaseUnitTest
public class AndFormulaTest {
	private static StandardServiceRegistry ssr;

	@BeforeEach
	public void prepareServiceRegistry() {
		ssr = ServiceRegistryUtil.serviceRegistry();
	}

	@AfterEach
	public void releaseServiceRegistry() {
		if ( ssr != null ) {
			StandardServiceRegistryBuilder.destroy( ssr );
		}
	}

	@Test
	public void testBindingEntityWithIdAndFormula() {
		try {
			new MetadataSources( ssr )
					.addAnnotatedClass( EntityWithIdAndFormula.class )
					.buildMetadata();
			fail( "Expecting failure from invalid mapping" );
		}
		catch (CannotForceNonNullableException e) {
			assertThat( e.getMessage(), startsWith( "Identifier property " ) );
		}
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-20382")
	public void testBindingEmbeddedIdWithFormula() {
		assertFormulaRejected(
				EntityWithEmbeddedIdAndFormula.class,
				"Identifier property '" + EntityWithEmbeddedIdAndFormula.class.getName()
						+ ".id.value' cannot map to a formula"
		);
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-20382")
	public void testBindingVersionWithFormula() {
		assertFormulaRejected(
				EntityWithVersionAndFormula.class,
				"Version property '" + EntityWithVersionAndFormula.class.getName()
						+ ".version' cannot map to a formula"
		);
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-20382")
	public void testBindingNonOptionalFormula() {
		assertFormulaRejected(
				EntityWithNonOptionalFormula.class,
				"Non-optional property '" + EntityWithNonOptionalFormula.class.getName()
						+ ".value' cannot map to a formula"
		);
	}

	private static void assertFormulaRejected(Class<?> entityClass, String message) {
		final var exception = assertThrows(
				CannotForceNonNullableException.class,
				() -> new MetadataSources( ssr )
						.addAnnotatedClass( entityClass )
						.buildMetadata()
		);
		assertEquals( message, exception.getMessage() );
	}

	@Entity
	public static class EntityWithIdAndFormula {
		@Id
		@Formula( value = "VALUE" )
		public Integer id;
	}

	@Embeddable
	public static class KeyWithFormula {
		public Integer key;
		@Formula("1")
		public Integer value;
	}

	@Entity(name = "EntityWithEmbeddedIdAndFormula")
	public static class EntityWithEmbeddedIdAndFormula {
		@EmbeddedId
		public KeyWithFormula id;
	}

	@Entity(name = "EntityWithVersionAndFormula")
	public static class EntityWithVersionAndFormula {
		@Id
		public Integer id;
		@Version
		@Formula("1")
		public Long version;
	}

	@Entity(name = "EntityWithNonOptionalFormula")
	public static class EntityWithNonOptionalFormula {
		@Id
		public Integer id;
		@Basic(optional = false)
		@Formula("1")
		public Integer value;
	}
}
