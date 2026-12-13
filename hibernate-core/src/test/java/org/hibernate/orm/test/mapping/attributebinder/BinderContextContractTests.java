package org.hibernate.orm.test.mapping.attributebinder;

import java.lang.annotation.Annotation;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;
import java.lang.annotation.ElementType;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Consumer;

import jakarta.persistence.ElementCollection;
import jakarta.persistence.Embedded;
import jakarta.persistence.Embeddable;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.MappedSuperclass;
import org.hibernate.annotations.Temporal;
import org.hibernate.mapping.RootClass;
import org.hibernate.persister.state.internal.HistoryStateManagement;
import org.hibernate.annotations.TypeBinderType;
import org.hibernate.binder.EntityMappingFinalizationContext;
import org.hibernate.cfg.StateManagementSettings;
import org.hibernate.cfg.MappingSettings;
import org.hibernate.orm.test.boot.MetadataBuildingTestHelper;
import org.hibernate.temporal.TemporalTableStrategy;
import org.hibernate.testing.orm.junit.Jira;
import org.hibernate.testing.orm.junit.SessionFactoryUtil;
import org.hibernate.boot.serial.MetadataSerialization;
import org.hibernate.boot.spi.MetadataImplementor;
import org.hibernate.testing.util.ServiceRegistryUtil;

import org.hibernate.AnnotationException;
import org.hibernate.binder.EmbeddableBindingContext;
import org.hibernate.binder.EntityBindingContext;
import org.hibernate.binder.TypeBinder;
import org.hibernate.boot.mapping.spi.CategorizedDomainModel;
import org.hibernate.boot.mapping.spi.EmbeddableUsageMetadata;
import org.hibernate.boot.mapping.spi.EntityTypeMetadata;
import org.hibernate.mapping.Component;
import org.hibernate.mapping.Column;
import org.hibernate.mapping.Collection;
import org.hibernate.mapping.PersistentClass;
import org.hibernate.models.spi.ClassDetails;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class BinderContextContractTests {
	private final Annotation annotation = mock( Annotation.class );
	private final TypeBinder<Annotation> binder = new TypeBinder<>() {
	};

	@Test
	void defaultEntityCallbackRejectsUnsupportedPlacement() {
		final EntityTypeMetadata entityType = mock( EntityTypeMetadata.class );
		final ClassDetails classDetails = mock( ClassDetails.class );
		when( entityType.getClassDetails() ).thenReturn( classDetails );
		when( classDetails.getName() ).thenReturn( "example.Customer" );
		when( annotation.toString() ).thenReturn( "@Example" );

		assertThatThrownBy( () -> binder.bind( annotation, new EntityContext( entityType ) ) )
				.isInstanceOf( AnnotationException.class )
				.hasMessage( "Annotation '@Example' may not be applied to entity type 'example.Customer'" );
	}

	@Test
	void defaultEmbeddableCallbackRejectsUnsupportedPlacement() {
		final EmbeddableUsageMetadata usage = mock( EmbeddableUsageMetadata.class );
		final org.hibernate.boot.mapping.spi.EmbeddableTypeMetadata type =
				mock( org.hibernate.boot.mapping.spi.EmbeddableTypeMetadata.class );
		final ClassDetails classDetails = mock( ClassDetails.class );
		when( usage.type() ).thenReturn( type );
		when( type.getClassDetails() ).thenReturn( classDetails );
		when( classDetails.getName() ).thenReturn( "example.Address" );
		when( annotation.toString() ).thenReturn( "@Example" );

		assertThatThrownBy( () -> binder.bind( annotation, new EmbeddableContext( usage ) ) )
				.isInstanceOf( AnnotationException.class )
				.hasMessage( "Annotation '@Example' may not be applied to embeddable type 'example.Address'" );
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21361")
	void independentContextsRejectUnavailableCapabilities() {
		var context = new EntityContext( null );
		assertThatThrownBy( context::getTemporalTableStrategy ).isInstanceOf( UnsupportedOperationException.class );
		assertThatThrownBy( () -> context.afterMappingBound( completed -> {} ) )
				.isInstanceOf( UnsupportedOperationException.class );
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21361")
	void lateCallbacksSeeCompletedMappingsAndAreScoped() {
		var events = new ArrayList<String>();
		var early = new ArrayList<EntityBindingContext>();
		var late = new ArrayList<EntityMappingFinalizationContext>();
		ProbeBinder.action.set( context -> {
			early.add( context );
			events.add( "early" );
			assertThat( context.getTemporalTableStrategy() ).isEqualTo( TemporalTableStrategy.SINGLE_TABLE );
			assertThatThrownBy( () -> context.afterMappingBound( null ) ).isInstanceOf( NullPointerException.class );
			Consumer<EntityMappingFinalizationContext> action = completed -> {
				late.add( completed );
				events.add( "late" );
				assertThat( completed.getPersistentClass() ).isSameAs( context.getPersistentClass() );
				assertThat( completed.getPersistentClass().getTable().getPrimaryKey().getColumns() ).hasSize( 1 );
				var collections = completed.getHierarchyCollections();
				assertThat( collections ).hasSize( 3 );
				assertThat( collections ).extracting( Collection::getRole ).isSorted();
				assertThat( collections ).allSatisfy( collection ->
						assertThat( collection.getOwner().getRootClass() ).isSameAs( context.getPersistentClass() ) );
				assertThatThrownBy( collections::clear ).isInstanceOf( UnsupportedOperationException.class );
				assertThatThrownBy( () -> context.afterMappingBound( ignored -> {} ) )
						.isInstanceOf( IllegalStateException.class );
			};
			context.afterMappingBound( action );
			context.afterMappingBound( action );
		} );
		try {
			for ( int bootstrap = 0; bootstrap < 2; bootstrap++ ) {
				buildProbeModel();
			}
			assertThat( events ).containsExactly( "early", "late", "late", "early", "late", "late" );
			assertThat( early.get( 0 ) ).isNotSameAs( early.get( 1 ) );
			for ( var context : early ) {
				assertThatThrownBy( () -> context.afterMappingBound( ignored -> {} ) )
						.isInstanceOf( IllegalStateException.class );
			}
			for ( var context : late ) {
				assertThatThrownBy( context::getHierarchyCollections ).isInstanceOf( IllegalStateException.class );
				assertThatThrownBy( context::getPersistentClass ).isInstanceOf( IllegalStateException.class );
			}
		}
		finally {
			ProbeBinder.action.remove();
		}
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21361")
	void lateFailuresPreserveCausesAndStopTheQueue() {
		for ( var failure : List.of( new AnnotationException( "invalid mapping" ), new IllegalArgumentException( "bad option" ) ) ) {
			var events = new ArrayList<String>();
			ProbeBinder.action.set( context -> {
				context.afterMappingBound( completed -> { throw failure; } );
				context.afterMappingBound( completed -> events.add( "unexpected" ) );
			} );
			try {
				if ( failure instanceof AnnotationException ) {
					assertThatThrownBy( BinderContextContractTests::buildProbeModel ).isSameAs( failure );
				}
				else {
					assertThatThrownBy( BinderContextContractTests::buildProbeModel )
							.isInstanceOf( AnnotationException.class )
							.hasCause( failure )
							.hasMessageContaining( "afterMappingBound" )
							.hasMessageContaining( ProbeEntity.class.getName() )
							.hasMessageContaining( Probe.class.getName() );
				}
				assertThat( events ).isEmpty();
			}
			finally {
				ProbeBinder.action.remove();
			}
		}
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21361")
	void temporalMetaPrecedenceAndCustomStateSelection() {
		ProbeBinder.action.set( context -> {
			var root = (RootClass) context.getPersistentClass();
			root.setStateManagementType( HistoryStateManagement.class );
			context.afterMappingBound( completed -> {
				assertThat( root.getStateManagementType() ).isEqualTo( HistoryStateManagement.class );
				assertThat( root.getTable().getColumns() ).extracting( Column::getName )
						.contains( "local_start", "local_end" ).doesNotContain( "meta_start", "meta_end" );
			} );
		} );
		try ( var registry = ServiceRegistryUtil.serviceRegistryBuilder()
				.applySetting( StateManagementSettings.TEMPORAL_TABLE_STRATEGY, TemporalTableStrategy.SINGLE_TABLE )
				.build() ) {
			MetadataBuildingTestHelper.buildMetadata( registry, DirectTemporal.class );
			for ( var entity : List.of( EqualMetaTemporal.class, InheritedMetaTemporal.class ) ) {
				var model = MetadataBuildingTestHelper.buildMetadata( registry, entity );
				assertThat( model.getEntityBinding( entity.getName() ).getTable().getColumns() )
						.extracting( Column::getName )
						.contains( "meta_start", "meta_end" );
			}
			assertThatThrownBy( () -> MetadataBuildingTestHelper.buildMetadata( registry, ConflictingMetaTemporal.class ) )
					.isInstanceOf( AnnotationException.class )
					.hasMessageContaining( ConflictingMetaTemporal.class.getName() )
					.hasMessageContaining( FirstTemporal.class.getName() )
					.hasMessageContaining( OtherTemporal.class.getName() );
		}
		finally {
			ProbeBinder.action.remove();
		}
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21361")
	void temporalStrategiesAreResolvedBeforeTheEarlyCallback() {
		for ( var strategy : List.of( TemporalTableStrategy.AUTO, TemporalTableStrategy.NATIVE ) ) {
			ProbeBinder.action.set( context -> assertThat( context.getTemporalTableStrategy() )
					.isEqualTo( TemporalTableStrategy.HISTORY_TABLE ) );
			try ( var registry = ServiceRegistryUtil.serviceRegistryBuilder()
					.applySetting( StateManagementSettings.TEMPORAL_TABLE_STRATEGY, strategy )
					.build() ) {
				MetadataBuildingTestHelper.buildMetadata( registry, ProbeEntity.class );
			}
			finally {
				ProbeBinder.action.remove();
			}
		}
	}

	@Retention(RetentionPolicy.RUNTIME)
	@Target(ElementType.TYPE)
	@Temporal(rowStart = "meta_start", rowEnd = "meta_end")
	public @interface FirstTemporal {}

	@Retention(RetentionPolicy.RUNTIME)
	@Target(ElementType.TYPE)
	@Temporal(rowStart = "meta_start", rowEnd = "meta_end")
	public @interface EqualTemporal {}

	@Retention(RetentionPolicy.RUNTIME)
	@Target(ElementType.TYPE)
	@Temporal(rowStart = "other_start", rowEnd = "other_end")
	public @interface OtherTemporal {}

	@Entity(name = "DirectTemporal")
	@Probe
	@FirstTemporal
	@OtherTemporal
	@Temporal(rowStart = "local_start", rowEnd = "local_end")
	public static class DirectTemporal {
		@Id long id;
	}

	@Entity(name = "EqualMetaTemporal")
	@FirstTemporal
	@EqualTemporal
	public static class EqualMetaTemporal {
		@Id long id;
	}

	@Entity(name = "ConflictingMetaTemporal")
	@FirstTemporal
	@OtherTemporal
	public static class ConflictingMetaTemporal {
		@Id long id;
	}

	@MappedSuperclass
	@FirstTemporal
	public static class TemporalParent {
		@Id long id;
	}

	@Entity(name = "InheritedMetaTemporal")
	public static class InheritedMetaTemporal extends TemporalParent {}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21361")
	void completedMetadataAndIndependentArchiveRestoresDoNotRepeatCallbacks() {
		var events = new ArrayList<String>();
		ProbeBinder.action.set( context -> {
			events.add( "early" );
			context.afterMappingBound( completed -> events.add( "late" ) );
		} );
		try ( var registry = ServiceRegistryUtil.serviceRegistryBuilder()
				.applySetting( MappingSettings.METADATA_SERIALIZATION_ENABLED, true )
				.build() ) {
			var metadata = (MetadataImplementor) MetadataBuildingTestHelper.buildMetadata( registry, ProbeEntity.class );
			var archive = MetadataSerialization.serialize( metadata );
			var firstRestore = archive.restore( registry ).getMetadata();
			var secondRestore = archive.restore( registry ).getMetadata();
			try ( var first = SessionFactoryUtil.buildSessionFactory( metadata );
					var archivedFirst = SessionFactoryUtil.buildSessionFactory( firstRestore );
					var archivedSecond = SessionFactoryUtil.buildSessionFactory( secondRestore ) ) {
				assertThat( first ).isNotSameAs( archivedFirst );
				assertThat( archivedFirst ).isNotSameAs( archivedSecond );
				assertThat( events ).containsExactly( "early", "late" );
			}
		}
		finally {
			ProbeBinder.action.remove();
		}
	}

	@Test
	@Jira("https://hibernate.atlassian.net/browse/HHH-21361")
	void earlierFailuresPreventLateWorkAndErrorsAreNotWrapped() {
		var events = new ArrayList<String>();
		var failure = new AnnotationException( "early validation failed" );
		ProbeBinder.action.set( context -> {
			context.afterMappingBound( completed -> events.add( "unexpected" ) );
			throw failure;
		} );
		try {
			assertThatThrownBy( BinderContextContractTests::buildProbeModel ).isSameAs( failure );
			assertThat( events ).isEmpty();
			var error = new AssertionError( "extension error" );
			ProbeBinder.action.set( context -> {
				context.afterMappingBound( completed -> { throw error; } );
				context.afterMappingBound( completed -> events.add( "unexpected" ) );
			} );
			assertThatThrownBy( BinderContextContractTests::buildProbeModel ).isSameAs( error );
			assertThat( events ).isEmpty();
		}
		finally {
			ProbeBinder.action.remove();
		}
	}

	private static void buildProbeModel() {
		try ( var registry = ServiceRegistryUtil.serviceRegistryBuilder()
				.applySetting( StateManagementSettings.TEMPORAL_TABLE_STRATEGY, TemporalTableStrategy.SINGLE_TABLE )
				.build() ) {
			MetadataBuildingTestHelper.buildMetadata( registry, ProbeEntity.class, ProbeChild.class, OtherEntity.class );
		}
	}

	@Retention(RetentionPolicy.RUNTIME)
	@Target(ElementType.TYPE)
	@TypeBinderType(binder = ProbeBinder.class)
	public @interface Probe {
	}

	public static class ProbeBinder implements TypeBinder<Probe> {
		static final ThreadLocal<Consumer<EntityBindingContext>> action = new ThreadLocal<>();

		@Override
		public void bind(Probe annotation, EntityBindingContext context) {
			action.get().accept( context );
		}
	}

	@Entity(name = "ProbeEntity")
	@Probe
	public static class ProbeEntity {
		@Id
		long id;
		@ElementCollection
		List<String> names;
		@Embedded
		ProbeDetails details;
	}

	@Embeddable
	public static class ProbeDetails {
		@ElementCollection
		List<String> labels;
	}

	@Entity(name = "ProbeChild")
	public static class ProbeChild extends ProbeEntity {
		@ElementCollection
		List<String> tags;
	}

	@Entity(name = "OtherEntity")
	public static class OtherEntity {
		@Id
		long id;
		@ElementCollection
		List<String> unrelated;
	}

	private record EntityContext(EntityTypeMetadata getEntityType) implements EntityBindingContext {
		@Override
		public CategorizedDomainModel getDomainModel() {
			return null;
		}

		@Override
		public PersistentClass getPersistentClass() {
			return null;
		}
	}

	private record EmbeddableContext(EmbeddableUsageMetadata getEmbeddableUsage)
			implements EmbeddableBindingContext {
		@Override
		public CategorizedDomainModel getDomainModel() {
			return null;
		}

		@Override
		public PersistentClass getPersistentClass() {
			return null;
		}

		@Override
		public Component getComponent() {
			return null;
		}
	}
}
