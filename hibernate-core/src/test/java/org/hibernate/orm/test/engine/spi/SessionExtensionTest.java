package org.hibernate.orm.test.engine.spi;

import jakarta.persistence.Id;
import jakarta.persistence.Entity;
import java.util.concurrent.atomic.AtomicReference;
import org.hibernate.boot.registry.BootstrapServiceRegistryBuilder;
import org.hibernate.boot.spi.MetadataImplementor;
import org.hibernate.orm.test.boot.MetadataBuildingTestHelper;
import org.hibernate.testing.orm.junit.SessionFactoryUtil;
import org.hibernate.testing.util.ServiceRegistryUtil;
import org.hibernate.boot.Metadata;
import org.hibernate.boot.internal.MetadataImpl;
import org.hibernate.boot.pipeline.internal.ResolvedMappingImplementor;
import org.hibernate.engine.extension.spi.Extension;
import org.hibernate.engine.extension.spi.ExtensionIntegration;
import org.hibernate.engine.extension.spi.ExtensionIntegrationContext;
import org.hibernate.engine.spi.SessionDelegatorBaseImpl;
import org.hibernate.engine.spi.SessionFactoryImplementor;
import org.hibernate.engine.spi.SessionImplementor;
import org.hibernate.integrator.spi.Integrator;
import org.hibernate.internal.util.SerializationHelper;
import org.hibernate.testing.orm.junit.BootstrapServiceRegistry;
import org.hibernate.testing.orm.junit.DomainModel;
import org.hibernate.testing.orm.junit.Jira;
import org.hibernate.testing.orm.junit.SessionFactory;
import org.hibernate.testing.orm.junit.SessionFactoryScope;
import org.junit.jupiter.api.Test;

import java.util.HashMap;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatIllegalStateException;

@DomainModel(annotatedClasses = {
		SessionExtensionTest.UselessEntity.class,
})
@BootstrapServiceRegistry(
		integrators = SessionExtensionTest.TestIntegrator.class,
		javaServices = @BootstrapServiceRegistry.JavaService(role = ExtensionIntegration.class,
				impl = SessionExtensionTest.TestExtensionIntegration.class)
)
@SessionFactory
public class SessionExtensionTest {

	@Test
	public void smoke(SessionFactoryScope scope) {
		scope.inSession( sessionImplementor -> {
			sessionImplementor.getExtension( MySometimesFailingExtensionStorage.class ).add( new ExtensionData( 1 ) );
			assertThat( sessionImplementor.getExtension( MySometimesFailingExtensionStorage.class ).get( 1 ) )
					.isNotNull();
		} );

		scope.inSession( sessionImplementor -> {
			assertThat( sessionImplementor.getExtension( MySometimesFailingExtensionStorage.class ).get( 1 ) )
					.isNull();
			sessionImplementor.getExtension( MySometimesFailingExtensionStorage.class ).add( new ExtensionData( 1 ) );
			assertThat( sessionImplementor.getExtension( MySometimesFailingExtensionStorage.class ).get( 1 ) )
					.isNotNull();
		} );
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21358")
	void lazyExtension(SessionFactoryScope scope) {
		scope.inSession( session -> {
			assertThat( session.getExtension( LazyExtension.class ) ).isNull();
			final var delegate = new SessionDelegatorBaseImpl( session );
			final var extension = delegate.getOrCreateExtension( LazyExtension.class, LazyExtension::new );
			assertThat( session.getExtension( LazyExtension.class ) ).isSameAs( extension );
			assertThat( session.getOrCreateExtension( LazyExtension.class, LazyExtension::new ) ).isSameAs( extension );
			assertThat( session.getOrCreateExtension(
					MySometimesFailingExtensionStorage.class,
					MySometimesFailingExtensionStorage::new
			) ).isSameAs( session.getExtension( MySometimesFailingExtensionStorage.class ) );
			try ( var restored = (SessionImplementor) SerializationHelper.clone( session ) ) {
				assertThat( restored.getExtension( LazyExtension.class ) ).isNull();
				assertThat( restored.getOrCreateExtension( LazyExtension.class, LazyExtension::new ) )
						.isNotSameAs( extension );
				assertThat( restored.getExtension( MySometimesFailingExtensionStorage.class ) ).isNotNull();
			}
		} );
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21358")
	void factoryExtension(SessionFactoryScope scope) {
		final var factory = scope.getSessionFactory();
		final var extension = factory.getExtension( LazyExtension.class );
		assertThat( extension ).isNotNull();
		assertThat( factory.getOrCreateExtension( LazyExtension.class, LazyExtension::new ) ).isSameAs( extension );
		assertThatIllegalStateException().isThrownBy( () -> factory.getOrCreateExtension(
				MySometimesFailingExtensionStorage.class,
				MySometimesFailingExtensionStorage::new
		) );
		scope.inSession( session -> {
			assertThat( session.getFactory().getExtension( LazyExtension.class ) ).isSameAs( extension );
			assertThat( session.getOrCreateExtension( LazyExtension.class, LazyExtension::new ) )
					.isNotSameAs( extension );
		} );
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21358")
	void bootstrapExtensionsAreScopedToIntegration() {
		final var extension = new LazyExtension();
		final var captured = new AtomicReference<Integrator.Context>();
		final var integrator = new Integrator() {
			@Override
			public void integrate(Metadata metadata, Context context, SessionFactoryImplementor factory) {
				assertThat( context.getExtension( LazyExtension.class ) ).isSameAs( extension );
				captured.set( context );
			}
		};
		try ( var bootstrap = new BootstrapServiceRegistryBuilder().applyIntegrator( integrator ).build();
				var registry = ServiceRegistryUtil.serviceRegistryBuilder( bootstrap ).build() ) {
			final var metadata = (MetadataImplementor) MetadataBuildingTestHelper.buildMetadata( registry, UselessEntity.class );
			final var bootModel = (MetadataImpl) ((ResolvedMappingImplementor) metadata).getResolvedMapping().metadata();
			bootModel.getBootstrapContext().getOrCreateExtension( LazyExtension.class, () -> extension );
			try ( var factory = SessionFactoryUtil.buildSessionFactory( metadata ) ) {
				assertThat( factory.isOpen() ).isTrue();
				assertThatIllegalStateException().isThrownBy( () -> captured.get().getExtension( LazyExtension.class ) );
			}
		}
	}

	public static class TestIntegrator implements Integrator {
		@Override
		public void integrate(Metadata metadata, Context context, SessionFactoryImplementor factory) {
			factory.getOrCreateExtension( LazyExtension.class, LazyExtension::new );
		}
	}

	private static class LazyExtension implements Extension {
	}

	public static class MySometimesFailingExtensionStorage implements Extension {
		Map<Integer, ExtensionData> data = new HashMap<>();

		public MySometimesFailingExtensionStorage() {
			throw new UnsupportedOperationException();
		}

		MySometimesFailingExtensionStorage(Map<Integer, ExtensionData> data) {
			this.data = data;
		}

		public void add(ExtensionData extension) {
			data.put( extension.number, extension );
		}

		public ExtensionData get(int number) {
			return data.get( number );
		}
	}

	public record ExtensionData(int number) {
	}

	@Entity(name = "ExtensionEntity")
	static class UselessEntity {
		@Id
		Long id;
	}

	public static class TestExtensionIntegration implements ExtensionIntegration<MySometimesFailingExtensionStorage> {

		@Override
		public Class<MySometimesFailingExtensionStorage> getExtensionType() {
			return MySometimesFailingExtensionStorage.class;
		}

		@Override
		public MySometimesFailingExtensionStorage createExtension(ExtensionIntegrationContext context) {
			return new MySometimesFailingExtensionStorage( new HashMap<>() );
		}
	}
}
