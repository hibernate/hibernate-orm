/*
 * SPDX-License-Identifier: Apache-2.0
 * Copyright Red Hat Inc. and Hibernate Authors
 */
package org.hibernate.orm.test.bytecode.enhance.embedded;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import jakarta.persistence.Embeddable;
import jakarta.persistence.Embedded;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.MappedSuperclass;
import org.hibernate.SessionFactory;
import org.hibernate.annotations.CompositeType;
import org.hibernate.boot.MetadataSources;
import org.hibernate.boot.registry.BootstrapServiceRegistryBuilder;
import org.hibernate.bytecode.enhance.internal.bytebuddy.EnhancerImpl;
import org.hibernate.bytecode.enhance.spi.DefaultEnhancementContext;
import org.hibernate.bytecode.enhance.spi.Enhancer;
import org.hibernate.bytecode.enhance.spi.UnloadedClass;
import org.hibernate.bytecode.enhance.spi.UnloadedField;
import org.hibernate.bytecode.internal.bytebuddy.ByteBuddyState;
import org.hibernate.engine.spi.CompositeTracker;
import org.hibernate.engine.spi.SessionFactoryImplementor;
import org.hibernate.orm.test.mapping.embeddable.strategy.usertype.embedded.Name;
import org.hibernate.orm.test.mapping.embeddable.strategy.usertype.embedded.NameCompositeUserType;
import org.hibernate.testing.orm.junit.Jira;
import org.hibernate.testing.util.ServiceRegistryUtil;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hibernate.cfg.SchemaToolingSettings.HBM2DDL_AUTO;
import static org.hibernate.cfg.StatisticsSettings.GENERATE_STATISTICS;

/// Tests that an entity enhanced with dirty tracking works with an embedded
/// value whose class does not track its own changes, because it is not
/// enhanced, or is enhanced without dirty tracking.
///
/// Each test enhances the classes of a small model with the real enhancer,
/// under the options given for each class, defines them in a class loader of
/// its own, builds a `SessionFactory` from them, and runs a scenario which
/// changes persistent state and reports what it reads back.
///
/// @author Steve Ebersole
public class UntrackedEmbeddedValueTests {

	/// How a class of the model is enhanced.
	enum Mode {
		/// Not enhanced
		NONE,
		/// Enhanced without dirty tracking
		PLAIN,
		/// Enhanced with dirty tracking
		TRACKED
	}

	/// Work done against the model, by a class defined in the same class
	/// loader as the model.
	public interface Scenario {
		String run(SessionFactory factory);
	}

	private static final Class<?>[] MODEL = {
			Owner.class, Address.class, NOwner.class, Outer.class, Inner.class,
			EmbBase.class, EmbSub.class, DOwner.class, Declined.class,
			Named.class, ROwner.class, Point.class
	};

	/// What [EmbeddedScenario] reports when every change was written, no
	/// update was issued for an unchanged entity, and the attribute is
	/// compared with the loaded state.
	private static final String ALL_WRITTEN_BY_COMPARISON =
			"in place: changed; replaced: replaced; other alone: changed/replaced; idle updates: 0; compared: true";

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-19344")
	void trackedEntityWithEmbeddableWhichIsNotEnhanced() throws Exception {
		assertThat( run( EmbeddedScenario.class, Owner.class, Map.of( Owner.class, Mode.TRACKED ) ) )
				.isEqualTo( ALL_WRITTEN_BY_COMPARISON );
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-19344")
	void trackedEntityWithEmbeddableEnhancedWithoutTracking() throws Exception {
		assertThat( run( EmbeddedScenario.class, Owner.class, Map.of( Owner.class, Mode.TRACKED, Address.class, Mode.PLAIN ) ) )
				.isEqualTo( ALL_WRITTEN_BY_COMPARISON );
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-19344")
	void trackedEntityAndEmbeddable() throws Exception {
		// nothing changes for a model which is tracked throughout
		assertThat( run( EmbeddedScenario.class, Owner.class, Map.of( Owner.class, Mode.TRACKED, Address.class, Mode.TRACKED ) ) )
				.isEqualTo( "in place: changed; replaced: replaced; other alone: changed/replaced; idle updates: 0; compared: false" );
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-19344")
	void nestedEmbeddableWhichIsNotEnhanced() throws Exception {
		assertThat( run( NestedScenario.class, NOwner.class, Map.of( NOwner.class, Mode.TRACKED, Outer.class, Mode.TRACKED ) ) )
				.isEqualTo( "in place: changed; replaced: replaced; compared: true" );
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-19344")
	void outerEmbeddableWhichIsNotEnhanced() throws Exception {
		assertThat( run( NestedScenario.class, NOwner.class, Map.of( NOwner.class, Mode.TRACKED, Inner.class, Mode.TRACKED ) ) )
				.isEqualTo( "in place: changed; replaced: replaced; compared: true" );
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-19344")
	void nestedEmbeddableWhichIsNotEnhancedInEntityWhichIsNotEnhanced() throws Exception {
		// the tracked outer embeddable is the holder which must tolerate the value
		assertThat( run( NestedScenario.class, NOwner.class, Map.of( Outer.class, Mode.TRACKED ) ) )
				.isEqualTo( "in place: changed; replaced: replaced; compared: true" );
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-19344")
	void embeddedAttributeInheritedFromMappedSuperclass() throws Exception {
		for ( var superclassMode : List.of( Mode.TRACKED, Mode.PLAIN ) ) {
			assertThat( run( EmbSubScenario.class, EmbSub.class, Map.of( EmbBase.class, superclassMode, EmbSub.class, Mode.TRACKED ) ) )
					.isEqualTo( "in place: changed; compared: true" );
		}
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-19344")
	void embeddableWhichTheEnhancerDeclines() throws Exception {
		// every class is offered to the enhancer, which declines the embeddable
		// for its accessor without a field of the same name
		final var loader = new ModelLoader();
		assertThat( run( loader, DeclinedScenario.class, DOwner.class, Map.of( DOwner.class, Mode.TRACKED, Declined.class, Mode.TRACKED ) ) )
				.isEqualTo( "in place: changed; compared: true" );
		assertThat( CompositeTracker.class.isAssignableFrom( loader.loadClass( Declined.class.getName() ) ) ).isFalse();
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21456")
	void compositeUserTypeAttributeDeclaredEmbedded() throws Exception {
		assertThat( run( NamedScenario.class, Named.class, Map.of( Named.class, Mode.TRACKED ) ) )
				.isEqualTo( "replaced: replaced" );
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-19344")
	void embeddableRecordIsNotComparedWithLoadedState() throws Exception {
		assertThat( run( RecordScenario.class, ROwner.class, Map.of( ROwner.class, Mode.TRACKED ) ) )
				.isEqualTo( "replaced: 3; compared: false" );
	}

	private String run(Class<? extends Scenario> scenario, Class<?> entity, Map<Class<?>, Mode> modes) throws Exception {
		return run( new ModelLoader(), scenario, entity, modes );
	}

	/// Builds a `SessionFactory` from the given entity, each class of the
	/// model enhanced as given and otherwise not at all, and runs the
	/// scenario against it.
	private String run(ModelLoader loader, Class<? extends Scenario> scenario, Class<?> entity, Map<Class<?>, Mode> modes)
			throws Exception {
		final Map<Mode, Enhancer> enhancers = new HashMap<>();
		for ( var type : MODEL ) {
			byte[] result = bytes( type );
			final var mode = modes.getOrDefault( type, Mode.NONE );
			if ( mode != Mode.NONE ) {
				if ( !enhancers.containsKey( mode ) ) {
					final var enhancer = enhancer( mode );
					for ( var discovered : MODEL ) {
						enhancer.discoverTypes( discovered.getName(), bytes( discovered ) );
					}
					enhancers.put( mode, enhancer );
				}
				final byte[] enhanced = enhancers.get( mode ).enhance( type.getName(), result );
				// null where the enhancer declines the class
				result = enhanced == null ? result : enhanced;
			}
			loader.definitions.put( type.getName(), result );
		}
		loader.definitions.put( scenario.getName(), bytes( scenario ) );
		try ( var bootstrap = new BootstrapServiceRegistryBuilder().applyClassLoader( loader ).build();
				var registry = ServiceRegistryUtil.serviceRegistryBuilder( bootstrap )
						.applySetting( HBM2DDL_AUTO, "create-drop" )
						.applySetting( GENERATE_STATISTICS, true )
						.build();
				var factory = new MetadataSources( registry )
						.addAnnotatedClass( loader.loadClass( entity.getName() ) )
						.buildMetadata()
						.buildSessionFactory() ) {
			return ( (Scenario) loader.loadClass( scenario.getName() ).getConstructor().newInstance() ).run( factory );
		}
	}

	/// Whether the persister of the given entity compares any attribute
	/// with the loaded state when the entity tracks its own changes.
	static boolean compared(SessionFactory factory, Class<?> entity) {
		return factory.unwrap( SessionFactoryImplementor.class )
				.getMappingMetamodel()
				.getEntityDescriptor( entity )
				.hasMutableProperties();
	}

	private static Enhancer enhancer(Mode mode) {
		return new EnhancerImpl( new DefaultEnhancementContext() {
			@Override
			public boolean doBiDirectionalAssociationManagement(UnloadedField field) {
				return false;
			}

			@Override
			public boolean doDirtyCheckingInline(UnloadedClass classDescriptor) {
				return mode == Mode.TRACKED;
			}
		}, new ByteBuddyState() );
	}

	private static byte[] bytes(Class<?> type) throws IOException {
		try ( var stream = type.getClassLoader().getResourceAsStream( type.getName().replace( '.', '/' ) + ".class" ) ) {
			return stream.readAllBytes();
		}
	}

	private static class ModelLoader extends ClassLoader {
		private final Map<String, byte[]> definitions = new HashMap<>();

		ModelLoader() {
			super( UntrackedEmbeddedValueTests.class.getClassLoader() );
			try {
				definitions.put( UntrackedEmbeddedValueTests.class.getName(), bytes( UntrackedEmbeddedValueTests.class ) );
			}
			catch (IOException e) {
				throw new UncheckedIOException( e );
			}
		}

		@Override
		protected Class<?> loadClass(String name, boolean resolve) throws ClassNotFoundException {
			if ( definitions.containsKey( name ) ) {
				var type = findLoadedClass( name );
				if ( type == null ) {
					final byte[] bytes = definitions.get( name );
					type = defineClass( name, bytes, 0, bytes.length );
				}
				return type;
			}
			return super.loadClass( name, resolve );
		}
	}

	public static class EmbeddedScenario implements Scenario {
		@Override
		public String run(SessionFactory factory) {
			factory.inTransaction( session -> {
				final var owner = new Owner();
				owner.setId( 1 );
				owner.setOther( "initial" );
				final var address = new Address();
				address.setCity( "initial" );
				owner.setHome( address );
				session.persist( owner );
			} );

			factory.inTransaction( session -> session.find( Owner.class, 1L ).getHome().setCity( "changed" ) );
			final String inPlace = factory.fromTransaction( session -> session.find( Owner.class, 1L ).getHome().getCity() );

			factory.inTransaction( session -> {
				final var address = new Address();
				address.setCity( "replaced" );
				session.find( Owner.class, 1L ).setHome( address );
			} );
			final String replaced = factory.fromTransaction( session -> session.find( Owner.class, 1L ).getHome().getCity() );

			factory.inTransaction( session -> session.find( Owner.class, 1L ).setOther( "changed" ) );
			final String other = factory.fromTransaction( session -> {
				final var owner = session.find( Owner.class, 1L );
				return owner.getOther() + "/" + owner.getHome().getCity();
			} );

			final var statistics = factory.getStatistics();
			final long updatesBefore = statistics.getEntityUpdateCount();
			factory.inTransaction( session -> session.find( Owner.class, 1L ).getHome().getCity() );
			final long idleUpdates = statistics.getEntityUpdateCount() - updatesBefore;

			return "in place: " + inPlace + "; replaced: " + replaced + "; other alone: " + other
					+ "; idle updates: " + idleUpdates + "; compared: " + compared( factory, Owner.class );
		}
	}

	public static class NestedScenario implements Scenario {
		@Override
		public String run(SessionFactory factory) {
			factory.inTransaction( session -> {
				final var owner = new NOwner();
				owner.setId( 1 );
				final var outer = new Outer();
				final var inner = new Inner();
				inner.setCity( "initial" );
				outer.setInner( inner );
				owner.setOuter( outer );
				session.persist( owner );
			} );

			factory.inTransaction( session -> session.find( NOwner.class, 1L ).getOuter().getInner().setCity( "changed" ) );
			final String inPlace = factory.fromTransaction( session -> session.find( NOwner.class, 1L ).getOuter().getInner().getCity() );

			factory.inTransaction( session -> {
				final var inner = new Inner();
				inner.setCity( "replaced" );
				session.find( NOwner.class, 1L ).getOuter().setInner( inner );
			} );
			final String replaced = factory.fromTransaction( session -> session.find( NOwner.class, 1L ).getOuter().getInner().getCity() );

			return "in place: " + inPlace + "; replaced: " + replaced + "; compared: " + compared( factory, NOwner.class );
		}
	}

	public static class EmbSubScenario implements Scenario {
		@Override
		public String run(SessionFactory factory) {
			factory.inTransaction( session -> {
				final var owner = new EmbSub();
				owner.setId( 1 );
				final var address = new Address();
				address.setCity( "initial" );
				owner.setHome( address );
				session.persist( owner );
			} );
			factory.inTransaction( session -> session.find( EmbSub.class, 1L ).getHome().setCity( "changed" ) );
			return "in place: " + factory.fromTransaction( session -> session.find( EmbSub.class, 1L ).getHome().getCity() )
					+ "; compared: " + compared( factory, EmbSub.class );
		}
	}

	public static class DeclinedScenario implements Scenario {
		@Override
		public String run(SessionFactory factory) {
			factory.inTransaction( session -> {
				final var owner = new DOwner();
				owner.setId( 1 );
				final var declined = new Declined();
				declined.setCity( "initial" );
				owner.setHome( declined );
				session.persist( owner );
			} );
			factory.inTransaction( session -> session.find( DOwner.class, 1L ).getHome().setCity( "changed" ) );
			return "in place: " + factory.fromTransaction( session -> session.find( DOwner.class, 1L ).getHome().getCity() )
					+ "; compared: " + compared( factory, DOwner.class );
		}
	}

	public static class NamedScenario implements Scenario {
		@Override
		public String run(SessionFactory factory) {
			factory.inTransaction( session -> {
				final var named = new Named();
				named.setId( 1 );
				named.setName( new Name( "initial", "initial" ) );
				session.persist( named );
			} );
			factory.inTransaction( session -> session.find( Named.class, 1L ).setName( new Name( "replaced", "replaced" ) ) );
			return "replaced: " + factory.fromTransaction( session -> session.find( Named.class, 1L ).getName().firstName() );
		}
	}

	public static class RecordScenario implements Scenario {
		@Override
		public String run(SessionFactory factory) {
			factory.inTransaction( session -> {
				final var owner = new ROwner();
				owner.setId( 1 );
				owner.setPoint( new Point( 1, 2 ) );
				session.persist( owner );
			} );
			factory.inTransaction( session -> session.find( ROwner.class, 1L ).setPoint( new Point( 3, 4 ) ) );
			return "replaced: " + factory.fromTransaction( session -> session.find( ROwner.class, 1L ).getPoint().x() )
					+ "; compared: " + compared( factory, ROwner.class );
		}
	}

	@Embeddable
	public static class Address {
		private String city;

		public String getCity() {
			return city;
		}

		public void setCity(String city) {
			this.city = city;
		}
	}

	@Entity(name = "Owner")
	public static class Owner {
		@Id
		private long id;
		private String other;
		@Embedded
		private Address home;

		public void setId(long id) {
			this.id = id;
		}

		public String getOther() {
			return other;
		}

		public void setOther(String other) {
			this.other = other;
		}

		public Address getHome() {
			return home;
		}

		public void setHome(Address home) {
			this.home = home;
		}
	}

	@Embeddable
	public static class Inner {
		private String city;

		public String getCity() {
			return city;
		}

		public void setCity(String city) {
			this.city = city;
		}
	}

	@Embeddable
	public static class Outer {
		private String label;
		@Embedded
		private Inner inner;

		public Inner getInner() {
			return inner;
		}

		public void setInner(Inner inner) {
			this.inner = inner;
		}
	}

	@Entity(name = "NOwner")
	public static class NOwner {
		@Id
		private long id;
		@Embedded
		private Outer outer;

		public void setId(long id) {
			this.id = id;
		}

		public Outer getOuter() {
			return outer;
		}

		public void setOuter(Outer outer) {
			this.outer = outer;
		}
	}

	@MappedSuperclass
	public static class EmbBase {
		@Id
		private long id;
		@Embedded
		private Address home;

		public void setId(long id) {
			this.id = id;
		}

		public Address getHome() {
			return home;
		}

		public void setHome(Address home) {
			this.home = home;
		}
	}

	@Entity(name = "EmbSub")
	public static class EmbSub extends EmbBase {
		private String other;
	}

	/// An embeddable which the enhancer declines: `getTown()` has no field
	/// named `town`, and the enhancer cannot know that the class is used
	/// with field access.
	@Embeddable
	public static class Declined {
		private String city;

		public String getCity() {
			return city;
		}

		public void setCity(String city) {
			this.city = city;
		}

		public String getTown() {
			return city;
		}
	}

	@Entity(name = "DOwner")
	public static class DOwner {
		@Id
		private long id;
		@Embedded
		private Declined home;

		public void setId(long id) {
			this.id = id;
		}

		public Declined getHome() {
			return home;
		}

		public void setHome(Declined home) {
			this.home = home;
		}
	}

	@Entity(name = "Named")
	public static class Named {
		@Id
		private long id;
		@Embedded
		@CompositeType(NameCompositeUserType.class)
		private Name name;

		public void setId(long id) {
			this.id = id;
		}

		public Name getName() {
			return name;
		}

		public void setName(Name name) {
			this.name = name;
		}
	}

	@Embeddable
	public record Point(int x, int y) {
	}

	@Entity(name = "ROwner")
	public static class ROwner {
		@Id
		private long id;
		@Embedded
		private Point point;

		public void setId(long id) {
			this.id = id;
		}

		public Point getPoint() {
			return point;
		}

		public void setPoint(Point point) {
			this.point = point;
		}
	}
}
