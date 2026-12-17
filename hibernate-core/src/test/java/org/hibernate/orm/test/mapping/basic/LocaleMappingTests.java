package org.hibernate.orm.test.mapping.basic;

import java.sql.Types;
import java.util.Locale;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

import org.hibernate.metamodel.mapping.JdbcMapping;
import org.hibernate.metamodel.mapping.internal.BasicAttributeMapping;
import org.hibernate.metamodel.spi.MappingMetamodelImplementor;
import org.hibernate.persister.entity.EntityPersister;
import org.hibernate.type.descriptor.jdbc.spi.JdbcTypeRegistry;

import org.hibernate.testing.orm.junit.DomainModel;
import org.hibernate.testing.orm.junit.Jira;
import org.hibernate.testing.orm.junit.ServiceRegistry;
import org.hibernate.testing.orm.junit.SessionFactory;
import org.hibernate.testing.orm.junit.SessionFactoryScope;
import org.hibernate.testing.orm.junit.Setting;
import org.junit.jupiter.api.Test;

import static org.hamcrest.MatcherAssert.assertThat;
import static org.hamcrest.Matchers.equalTo;
import static org.hibernate.cfg.MappingSettings.PREFER_LOCALE_LANGUAGE_TAG;

/**
 * @author Steve Ebersole
 */
@ServiceRegistry(settings = @Setting(name = PREFER_LOCALE_LANGUAGE_TAG, value = "true"))
@DomainModel(annotatedClasses = LocaleMappingTests.EntityWithLocale.class)
@SessionFactory
public class LocaleMappingTests {

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21451")
	public void verifyMappings(SessionFactoryScope scope) {
		final MappingMetamodelImplementor mappingMetamodel = scope.getSessionFactory()
				.getRuntimeMetamodels()
				.getMappingMetamodel();
		final JdbcTypeRegistry jdbcRegistry = mappingMetamodel.getTypeConfiguration().getJdbcTypeRegistry();
		final EntityPersister entityDescriptor = mappingMetamodel.findEntityDescriptor(EntityWithLocale.class);

		final BasicAttributeMapping duration = (BasicAttributeMapping) entityDescriptor.findAttributeMapping("locale");
		final JdbcMapping jdbcMapping = duration.getJdbcMapping();
		assertThat(jdbcMapping.getJavaTypeDescriptor().getJavaTypeClass(), equalTo(Locale.class));
		assertThat( jdbcMapping.getJdbcType(), equalTo( jdbcRegistry.getDescriptor( Types.VARCHAR)));

		scope.inTransaction(
				(session) -> {
					session.persist(new EntityWithLocale(1, Locale.US));
				}
		);

		scope.inTransaction( session -> {
			final var stored = session.createNativeQuery( "select locale from EntityWithLocale", String.class )
					.getSingleResult();
			assertThat( stored, equalTo( "en-US" ) );
			final var entity = session.find( EntityWithLocale.class, 1 );
			assertThat( entity.locale, equalTo( Locale.US ) );
			session.remove( entity );
		} );
	}

	@Entity(name = "EntityWithLocale")
	@Table(name = "EntityWithLocale")
	public static class EntityWithLocale {
		@Id
		private Integer id;

		//tag::basic-Locale-example[]
		// mapped as VARCHAR
		private Locale locale;
		//end::basic-Locale-example[]

		public EntityWithLocale() {
		}

		public EntityWithLocale(Integer id, Locale locale) {
			this.id = id;
			this.locale = locale;
		}
	}
}
