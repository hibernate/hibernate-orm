package org.hibernate.orm.test.bytecode.enhance.capability;

import org.hibernate.testing.orm.junit.SessionFactoryUtil;
import org.hibernate.boot.pipeline.internal.source.MappingSources;
import org.hibernate.orm.test.boot.MetadataBuildingTestHelper;
import java.io.IOException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import jakarta.persistence.ElementCollection;
import jakarta.persistence.Embeddable;
import jakarta.persistence.Embedded;
import jakarta.persistence.EmbeddedId;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.MappedSuperclass;
import jakarta.persistence.OneToOne;
import org.hibernate.SessionFactory;
import org.hibernate.annotations.CompositeType;
import org.hibernate.boot.registry.BootstrapServiceRegistryBuilder;
import org.hibernate.bytecode.enhance.InconsistentEnhancementException;
import org.hibernate.bytecode.enhance.VersionMismatchException;
import org.hibernate.bytecode.enhance.spi.EnhancementInfo;
import org.hibernate.bytecode.enhance.spi.Enhancer;
import org.hibernate.bytecode.internal.bytebuddy.ByteBuddyState;
import org.hibernate.orm.test.mapping.embeddable.strategy.usertype.embedded.Name;
import org.hibernate.orm.test.mapping.embeddable.strategy.usertype.embedded.NameCompositeUserType;
import org.hibernate.testing.bytecode.enhancement.EnhancementTestConfiguration;
import org.hibernate.testing.orm.junit.Jira;
import org.hibernate.testing.util.ServiceRegistryUtil;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/// Tests for the check, made while a `SessionFactory` is built, that classes
/// of the model which are used together were enhanced with dirty tracking
/// consistently.
///
/// Each test enhances the classes of a small model with the real enhancer,
/// under the options given for each class, defines them in a class loader of
/// its own, and builds a `SessionFactory` from them. A model which is accepted
/// then runs a scenario which changes persistent state and reads it back.
///
/// @author Steve Ebersole
public class EnhancementCapabilityCheckTests {

	/// How a class of the model is enhanced.
	enum Mode {
		/// Not enhanced
		NONE,
		/// Enhanced without dirty tracking
		PLAIN,
		/// Enhanced with dirty tracking
		TRACKED,
		/// Enhanced with dirty tracking and association management
		MANAGED
	}

	/// Work done against the model, by a class defined in the same class
	/// loader as the model.
	public interface Scenario {
		String run(SessionFactory factory);
	}

	private static final Class<?>[] MODEL = {
			Owner.class, Address.class, EmbBase.class, EmbSub.class, Sub.class, Base.class,
			NOwner.class, Outer.class, Inner.class, Parent.class, Child.class, Person.class, Passport.class,
			Exempt.class, ExemptKey.class, Point.class, Named.class, Stateless.class, StatelessSub.class
	};

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21454")
	void trackedEntityIsAcceptedWithEmbeddableWhichIsNotTracked() throws Exception {
		// not refused: the attribute is compared with the loaded state, see HHH-19344
		for ( var embeddableMode : List.of( Mode.NONE, Mode.PLAIN ) ) {
			assertThat( run( EmbeddedScenario.class, List.of( Owner.class ),
					Map.of( Owner.class, Mode.TRACKED, Address.class, embeddableMode ) ) ).isEqualTo( "city=changed" );
		}
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21454")
	void trackedEmbeddableIsAcceptedWithNestedEmbeddableWhichIsNotTracked() throws Exception {
		assertThat( run( NestedScenario.class, List.of( NOwner.class ),
				Map.of( Outer.class, Mode.TRACKED ) ) ).isEqualTo( "city=changed" );
		assertThat( run( NestedScenario.class, List.of( NOwner.class ),
				Map.of( NOwner.class, Mode.TRACKED, Outer.class, Mode.TRACKED ) ) ).isEqualTo( "city=changed" );
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21454")
	void embeddedAttributeInheritedFromMappedSuperclassIsAcceptedWithEmbeddableWhichIsNotTracked() throws Exception {
		for ( var superclassMode : List.of( Mode.TRACKED, Mode.PLAIN ) ) {
			assertThat( run( EmbSubScenario.class, List.of( EmbSub.class ),
					Map.of( EmbBase.class, superclassMode, EmbSub.class, Mode.TRACKED ) ) ).isEqualTo( "city=changed" );
		}
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21454")
	void trackedEntityBeneathEntityWhichIsNotTrackedIsRefused() {
		assertRefused(
				List.of( Parent.class, Child.class ),
				Map.of( Child.class, Mode.TRACKED ),
				violation( Parent.class, "is not enhanced", Child.class, "an entity of the same hierarchy, is enhanced with dirty tracking" )
		);
		assertRefused(
				List.of( Parent.class, Child.class ),
				Map.of( Parent.class, Mode.PLAIN, Child.class, Mode.TRACKED ),
				violation( Parent.class, "is enhanced without dirty tracking", Child.class, "an entity of the same hierarchy, is enhanced with dirty tracking" )
		);
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21454")
	void entityWhichIsNotTrackedBeneathTrackedEntityIsRefused() {
		assertRefused(
				List.of( Parent.class, Child.class ),
				Map.of( Parent.class, Mode.TRACKED ),
				violation( Child.class, "is not enhanced", Parent.class, "an entity of the same hierarchy, is enhanced with dirty tracking" )
		);
		assertRefused(
				List.of( Parent.class, Child.class ),
				Map.of( Parent.class, Mode.TRACKED, Child.class, Mode.PLAIN ),
				violation( Child.class, "is enhanced without dirty tracking", Parent.class, "an entity of the same hierarchy, is enhanced with dirty tracking" )
		);
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21454")
	void trackedEntityBeneathMappedSuperclassWhichIsNotEnhancedIsRefused() {
		assertRefused(
				List.of( Sub.class ),
				Map.of( Sub.class, Mode.TRACKED ),
				violation( Base.class, "is not enhanced", Sub.class, "an entity which extends it, is enhanced with dirty tracking" )
		);
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21454")
	void everyViolationIsReportedInOrderOfClassName() {
		assertThatThrownBy( () -> run(
				null,
				List.of( Sub.class, Parent.class, Child.class ),
				Map.of( Sub.class, Mode.TRACKED, Child.class, Mode.TRACKED )
		) )
				.isInstanceOfSatisfying( InconsistentEnhancementException.class, e -> {
					final String message = e.getMessage();
					final int base = message.indexOf( "'" + Base.class.getName() + "' is not enhanced" );
					final int parent = message.indexOf( "'" + Parent.class.getName() + "' is not enhanced" );
					assertThat( base ).isPositive();
					assertThat( parent ).isGreaterThan( base );
					assertThat( message ).contains( "Enhance all classes of the model again, using the same options" );
				} );
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21454")
	void classEnhancedByAnotherVersionIsReportedFirst() {
		// StaleChild carries the annotation of a tracked class enhanced by another
		// version, beneath an entity which is not enhanced: both checks object
		try ( var registry = ServiceRegistryUtil.serviceRegistry() ) {
			assertThatThrownBy( () -> SessionFactoryUtil.buildSessionFactory( MetadataBuildingTestHelper.buildMetadata(
					registry,
					StaleParent.class,
					StaleChild.class
				) )
					.close() )
					.isInstanceOf( VersionMismatchException.class );
		}
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21454")
	void uniformModelsAreAccepted() throws Exception {
		for ( var mode : Mode.values() ) {
			assertThat( run( EmbeddedScenario.class, List.of( Owner.class ),
					Map.of( Owner.class, mode, Address.class, mode ) ) ).isEqualTo( "city=changed" );
			assertThat( run( NestedScenario.class, List.of( NOwner.class ),
					Map.of( NOwner.class, mode, Outer.class, mode, Inner.class, mode ) ) ).isEqualTo( "city=changed" );
			assertThat( run( HierarchyScenario.class, List.of( Parent.class, Child.class ),
					Map.of( Parent.class, mode, Child.class, mode ) ) ).isEqualTo( "inherited only: changed; own only: changed" );
			assertThat( run( SubScenario.class, List.of( Sub.class ),
					Map.of( Base.class, mode, Sub.class, mode ) ) ).isEqualTo( "inherited only: changed; own only: changed" );
		}
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21454")
	void entityWhichIsNotTrackedIsAcceptedWithTrackedEmbeddable() throws Exception {
		for ( var ownerMode : List.of( Mode.NONE, Mode.PLAIN ) ) {
			assertThat( run( EmbeddedScenario.class, List.of( Owner.class ),
					Map.of( Owner.class, ownerMode, Address.class, Mode.TRACKED ) ) ).isEqualTo( "city=changed" );
		}
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21454")
	void mappedSuperclassEnhancedWithoutTrackingIsAcceptedBeneathTrackedEntity() throws Exception {
		assertThat( run( SubScenario.class, List.of( Sub.class ),
				Map.of( Base.class, Mode.PLAIN, Sub.class, Mode.TRACKED ) ) )
				.isEqualTo( "inherited only: changed; own only: changed" );
		assertThat( run( EmbSubScenario.class, List.of( EmbSub.class ),
				Map.of( EmbBase.class, Mode.PLAIN, EmbSub.class, Mode.TRACKED, Address.class, Mode.TRACKED ) ) )
				.isEqualTo( "city=changed" );
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21454")
	void trackedMappedSuperclassIsAcceptedAboveEntityWhichIsNotTracked() throws Exception {
		for ( var entityMode : List.of( Mode.NONE, Mode.PLAIN ) ) {
			assertThat( run( SubScenario.class, List.of( Sub.class ),
					Map.of( Base.class, Mode.TRACKED, Sub.class, entityMode ) ) )
					.isEqualTo( "inherited only: changed; own only: changed" );
		}
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21454")
	void mappedSuperclassWithoutPersistentStateNeedNotBeEnhanced() throws Exception {
		assertThat( run( StatelessScenario.class, List.of( StatelessSub.class ),
				Map.of( StatelessSub.class, Mode.TRACKED ) ) ).isEqualTo( "name=changed" );
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21454")
	void identifiersRecordsAndCollectionsOfEmbeddablesAreExempt() throws Exception {
		assertThat( run( ExemptScenario.class, List.of( Exempt.class ), Map.of( Exempt.class, Mode.TRACKED ) ) )
				.isEqualTo( "point=3, cities=[changed]" );
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21454")
	void compositeUserTypeAttributeIsExempt() throws Exception {
		assertThat( run( NamedScenario.class, List.of( Named.class ), Map.of( Named.class, Mode.TRACKED ) ) )
				.isEqualTo( "name=changed" );
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21454")
	void associationManagementOnOneSideIsNotVerified() throws Exception {
		assertThat( run( AssociationScenario.class, List.of( Person.class, Passport.class ),
				Map.of( Person.class, Mode.MANAGED, Passport.class, Mode.TRACKED ) ) )
				.startsWith( "set owning -> inverse synced; set inverse -> owning not synced" );
	}

	private static String violation(Class<?> lacking, String lackingState, Class<?> other, String otherState) {
		return "'" + lacking.getName() + "' " + lackingState + ", but '" + other.getName() + "', " + otherState;
	}

	private void assertRefused(List<Class<?>> entities, Map<Class<?>, Mode> modes, String violation) {
		assertThatThrownBy( () -> run( null, entities, modes ) )
				.isInstanceOf( InconsistentEnhancementException.class )
				.hasMessageContaining( violation )
				.hasMessageEndingWith( "Enhance all classes of the model again, using the same options" );
	}

	/// Builds a `SessionFactory` from the given entities, each class of the
	/// model enhanced as given and otherwise not at all, and runs the scenario
	/// against it, if there is one.
	private String run(Class<? extends Scenario> scenario, List<Class<?>> entities, Map<Class<?>, Mode> modes) throws Exception {
		final var loader = new ModelLoader();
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
				result = enhancers.get( mode ).enhance( type.getName(), result );
				assertThat( result ).isNotNull();
			}
			loader.definitions.put( type.getName(), result );
		}
		if ( scenario != null ) {
			loader.definitions.put( scenario.getName(), bytes( scenario ) );
		}
		try ( var bootstrap = new BootstrapServiceRegistryBuilder().applyClassLoader( loader ).build();
				var registry = ServiceRegistryUtil.serviceRegistryBuilder( bootstrap )
						.applySetting( "hibernate.hbm2ddl.auto", "create-drop" )
						.build() ) {
			final var metadataSources = new MappingSources();
			for ( var entity : entities ) {
				metadataSources.addManagedClass( loader.loadClass( entity.getName() ) );
			}
			try ( var factory = SessionFactoryUtil.buildSessionFactory( MetadataBuildingTestHelper.buildMetadata(
					registry,
					metadataSources
				) ) ) {
				return scenario == null
						? null
						: ( (Scenario) loader.loadClass( scenario.getName() ).getConstructor().newInstance() ).run( factory );
			}
		}
	}

	private static Enhancer enhancer(Mode mode) {
		return EnhancementTestConfiguration.createEnhancer( new EnhancementTestConfiguration() {
			@Override
			public boolean doBiDirectionalAssociationManagement() {
				return mode == Mode.MANAGED;
			}

			@Override
			public boolean doDirtyCheckingInline() {
				return mode != Mode.PLAIN;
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
			super( EnhancementCapabilityCheckTests.class.getClassLoader() );
			try {
				definitions.put( EnhancementCapabilityCheckTests.class.getName(), bytes( EnhancementCapabilityCheckTests.class ) );
			}
			catch (IOException e) {
				throw new java.io.UncheckedIOException( e );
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
				final var address = new Address();
				address.setCity( "initial" );
				owner.setHome( address );
				session.persist( owner );
			} );
			factory.inTransaction( session -> session.find( Owner.class, 1L ).getHome().setCity( "changed" ) );
			return factory.fromTransaction( session -> "city=" + session.find( Owner.class, 1L ).getHome().getCity() );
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
			return factory.fromTransaction( session -> "city=" + session.find( EmbSub.class, 1L ).getHome().getCity() );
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
			return factory.fromTransaction( session -> "city=" + session.find( NOwner.class, 1L ).getOuter().getInner().getCity() );
		}
	}

	public static class HierarchyScenario implements Scenario {
		@Override
		public String run(SessionFactory factory) {
			factory.inTransaction( session -> {
				final var child = new Child();
				child.setId( 1 );
				child.setName( "initial" );
				child.setOwn( "initial" );
				session.persist( child );
			} );
			factory.inTransaction( session -> {
				final var second = new Child();
				second.setId( 2 );
				second.setName( "initial" );
				second.setOwn( "initial" );
				session.persist( second );
			} );
			factory.inTransaction( session -> session.find( Child.class, 1L ).setName( "changed" ) );
			factory.inTransaction( session -> session.find( Child.class, 2L ).setOwn( "changed" ) );
			return factory.fromTransaction( session -> "inherited only: " + session.find( Child.class, 1L ).getName()
					+ "; own only: " + session.find( Child.class, 2L ).getOwn() );
		}
	}

	public static class SubScenario implements Scenario {
		@Override
		public String run(SessionFactory factory) {
			factory.inTransaction( session -> {
				final var sub = new Sub();
				sub.setId( 1 );
				sub.setName( "initial" );
				sub.setOwn( "initial" );
				session.persist( sub );
			} );
			factory.inTransaction( session -> {
				final var second = new Sub();
				second.setId( 2 );
				second.setName( "initial" );
				second.setOwn( "initial" );
				session.persist( second );
			} );
			factory.inTransaction( session -> session.find( Sub.class, 1L ).setName( "changed" ) );
			factory.inTransaction( session -> session.find( Sub.class, 2L ).setOwn( "changed" ) );
			return factory.fromTransaction( session -> "inherited only: " + session.find( Sub.class, 1L ).getName()
					+ "; own only: " + session.find( Sub.class, 2L ).getOwn() );
		}
	}

	public static class AssociationScenario implements Scenario {
		@Override
		public String run(SessionFactory factory) {
			final var person = new Person();
			person.setId( 1 );
			final var passport = new Passport();
			passport.setId( 1 );
			// set one side only, in memory
			person.setPassport( passport );
			final String owningSet = "set owning -> inverse " + ( passport.getPerson() == person ? "synced" : "not synced" );
			final var person2 = new Person();
			person2.setId( 2 );
			final var passport2 = new Passport();
			passport2.setId( 2 );
			passport2.setPerson( person2 );
			final String inverseSet = "set inverse -> owning " + ( person2.getPassport() == passport2 ? "synced" : "not synced" );
			factory.inTransaction( session -> {
				session.persist( passport );
				session.persist( person );
				session.persist( passport2 );
				session.persist( person2 );
			} );
			return owningSet + "; " + inverseSet + "; stored 2nd link="
					+ factory.fromTransaction( session -> session.find( Person.class, 2L ).getPassport() != null );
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

	@MappedSuperclass
	public static class Base {
		@Id
		private long id;
		private String name;

		public void setId(long id) {
			this.id = id;
		}

		public String getName() {
			return name;
		}

		public void setName(String name) {
			this.name = name;
		}
	}

	@Entity(name = "Sub")
	public static class Sub extends Base {
		private String own;

		public String getOwn() {
			return own;
		}

		public void setOwn(String own) {
			this.own = own;
		}
	}

	@Entity(name = "Parent")
	public static class Parent {
		@Id
		private long id;
		private String name;

		public void setId(long id) {
			this.id = id;
		}

		public String getName() {
			return name;
		}

		public void setName(String name) {
			this.name = name;
		}
	}

	@Entity(name = "Child")
	public static class Child extends Parent {
		private String own;

		public String getOwn() {
			return own;
		}

		public void setOwn(String own) {
			this.own = own;
		}
	}

	@Entity(name = "Person")
	public static class Person {
		@Id
		private long id;
		@OneToOne
		private Passport passport;

		public void setId(long id) {
			this.id = id;
		}

		public Passport getPassport() {
			return passport;
		}

		public void setPassport(Passport passport) {
			this.passport = passport;
		}
	}

	@Entity(name = "Passport")
	public static class Passport {
		@Id
		private long id;
		@OneToOne(mappedBy = "passport")
		private Person person;

		public void setId(long id) {
			this.id = id;
		}

		public Person getPerson() {
			return person;
		}

		public void setPerson(Person person) {
			this.person = person;
		}
	}

	public static class ExemptScenario implements Scenario {
		@Override
		public String run(SessionFactory factory) {
			factory.inTransaction( session -> {
				final var exempt = new Exempt();
				exempt.setKey( new ExemptKey( 1 ) );
				exempt.setPoint( new Point( 1, 2 ) );
				final var address = new Address();
				address.setCity( "initial" );
				exempt.getAddresses().add( address );
				session.persist( exempt );
			} );
			factory.inTransaction( session -> {
				final var exempt = session.find( Exempt.class, new ExemptKey( 1 ) );
				exempt.setPoint( new Point( 3, 4 ) );
				exempt.getAddresses().get( 0 ).setCity( "changed" );
			} );
			return factory.fromTransaction( session -> {
				final var exempt = session.find( Exempt.class, new ExemptKey( 1 ) );
				return "point=" + exempt.getPoint().x() + ", cities="
						+ exempt.getAddresses().stream().map( Address::getCity ).toList();
			} );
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
			factory.inTransaction( session -> session.find( Named.class, 1L ).setName( new Name( "changed", "changed" ) ) );
			return factory.fromTransaction( session -> "name=" + session.find( Named.class, 1L ).getName().firstName() );
		}
	}

	@Embeddable
	public static class ExemptKey {
		private long code;

		public ExemptKey() {
		}

		public ExemptKey(long code) {
			this.code = code;
		}

		@Override
		public boolean equals(Object other) {
			return other instanceof ExemptKey key && key.code == code;
		}

		@Override
		public int hashCode() {
			return Long.hashCode( code );
		}
	}

	@Embeddable
	public record Point(int x, int y) {
	}

	@Entity(name = "Exempt")
	public static class Exempt {
		@EmbeddedId
		private ExemptKey key;
		@Embedded
		private Point point;
		@ElementCollection
		private List<Address> addresses = new ArrayList<>();

		public void setKey(ExemptKey key) {
			this.key = key;
		}

		public Point getPoint() {
			return point;
		}

		public void setPoint(Point point) {
			this.point = point;
		}

		public List<Address> getAddresses() {
			return addresses;
		}
	}

	@Entity(name = "Named")
	public static class Named {
		@Id
		private long id;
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

	public static class StatelessScenario implements Scenario {
		@Override
		public String run(SessionFactory factory) {
			factory.inTransaction( session -> {
				final var entity = new StatelessSub();
				entity.setId( 1L );
				entity.setName( "initial" );
				session.persist( entity );
			} );
			factory.inTransaction( session -> session.find( StatelessSub.class, 1L ).setName( "changed" ) );
			return factory.fromTransaction( session -> "name=" + session.find( StatelessSub.class, 1L ).getName() );
		}
	}

	/// Declares no persistent attribute of its own.
	@MappedSuperclass
	public abstract static class Stateless {
		public abstract Long getId();

		public abstract void setId(Long id);
	}

	@Entity(name = "StatelessSub")
	public static class StatelessSub extends Stateless {
		@Id
		private Long id;
		private String name;

		@Override
		public Long getId() {
			return id;
		}

		@Override
		public void setId(Long id) {
			this.id = id;
		}

		public String getName() {
			return name;
		}

		public void setName(String name) {
			this.name = name;
		}
	}

	/// Not enhanced, and so at odds with [StaleChild] on dirty tracking.
	@Entity(name = "StaleParent")
	public static class StaleParent {
		@Id
		private long id;
	}

	/// Not really enhanced: it only declares the annotation, which is all the
	/// checks read.
	@Entity(name = "StaleChild")
	@EnhancementInfo(version = "0.0.0.Stale", includesDirtyChecking = true, includesAssociationManagement = false)
	public static class StaleChild extends StaleParent {
		private String name;
	}
}
