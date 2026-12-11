package org.hibernate.orm.test.annotations.override.mappedsuperclass;

import jakarta.persistence.Access;
import jakarta.persistence.AccessType;
import jakarta.persistence.AttributeOverride;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.MappedSuperclass;

import org.hibernate.AnnotationException;
import org.hibernate.boot.pipeline.internal.MetadataBuildingHelper;
import org.hibernate.boot.pipeline.internal.source.MappingSources;
import org.hibernate.testing.orm.junit.Jira;
import org.hibernate.testing.orm.junit.JiraKey;
import org.hibernate.testing.orm.junit.ServiceRegistry;
import org.hibernate.testing.orm.junit.ServiceRegistryScope;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * A field of a mapped superclass may not be mapped a second time through a
 * property accessor of the entity. Originally a test that this mapping did
 * not fail with an internal error.
 *
 * @author Stanislav Gubanov
 */
@JiraKey(value = "HHH-11771")
@ServiceRegistry
public class MappedSuperClassBasicPropertyIdAttributeOverrideTest {

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21416")
	public void test(ServiceRegistryScope scope) {
		final var sources = new MappingSources()
				.addManagedClass( BaseMappedSuperClass.class )
				.addManagedClass( ExtendBase.class );
		final var exception = assertThrows(
				AnnotationException.class,
				() -> MetadataBuildingHelper.buildMetadata( scope.getRegistry(), sources )
		);
		assertTrue( exception.getMessage().contains( "named 'uid'" ), exception.getMessage() );
	}

	@MappedSuperclass
	@Access(AccessType.FIELD)
	public static class BaseMappedSuperClass {

		@Id
		Long uid;

		public Long getUid() {
			return uid;
		}

		public void setUid(Long uid) {
			this.uid = uid;
		}
	}

	@Entity
	public static class ExtendBase extends BaseMappedSuperClass {

		@Access(AccessType.PROPERTY)
		@Override
		@AttributeOverride(name = "uid", column = @Column(name = "id_extend_table", insertable = false, updatable = false))
		public Long getUid() {
			return super.getUid();
		}
	}

}
