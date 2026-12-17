package org.hibernate.orm.test.action.queue;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import org.hibernate.Hibernate;
import org.hibernate.action.internal.EntityDeleteAction;
import org.hibernate.action.queue.internal.constraint.DeferrableConstraintMode;
import org.hibernate.action.queue.internal.decompose.entity.DeleteDecomposerStandard;
import org.hibernate.action.queue.internal.decompose.entity.EntityDeleteBindPlan;
import org.hibernate.action.queue.internal.graph.Graph;
import org.hibernate.action.queue.internal.graph.GroupNode;
import org.hibernate.action.queue.internal.graph.StandardGraphBuilder;
import org.hibernate.action.queue.internal.plan.FlushOperationGroup;
import org.hibernate.action.queue.spi.PlanningOptions;
import org.hibernate.action.queue.spi.StatementShapeKey;
import org.hibernate.engine.spi.SessionImplementor;
import org.hibernate.persister.entity.EntityPersister;
import org.hibernate.testing.orm.junit.DomainModel;
import org.hibernate.testing.orm.junit.JiraKey;
import org.hibernate.testing.orm.junit.SessionFactory;
import org.hibernate.testing.orm.junit.SessionFactoryScope;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Inheritance;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.OneToMany;
import jakarta.persistence.OneToOne;
import jakarta.persistence.Table;

import static jakarta.persistence.CascadeType.REMOVE;
import static jakarta.persistence.FetchType.LAZY;
import static jakarta.persistence.InheritanceType.SINGLE_TABLE;
import static org.hibernate.action.queue.spi.PlanningOptions.UniqueCycleStrategy.IGNORE_UNIQUE_EDGES_IN_CYCLES;
import static org.assertj.core.api.Assertions.assertThat;

/// The tables form the cycle `map -> job -> map` through a job subtype that is never persisted, but the
/// deleted rows do not: planning the 601 deletes must not order every map against every job.
@JiraKey("HHH-21334")
@DomainModel(annotatedClasses = {
		DeleteTableCyclePlanningTest.Flight.class,
		DeleteTableCyclePlanningTest.FlightMap.class,
		DeleteTableCyclePlanningTest.Job.class,
		DeleteTableCyclePlanningTest.ViewerJob.class,
		DeleteTableCyclePlanningTest.ExportJob.class
})
@SessionFactory
public class DeleteTableCyclePlanningTest {
	private static final int MAPS = 300;

	@AfterEach
	void dropData(SessionFactoryScope scope) {
		scope.dropData();
	}

	@Test
	void removesAFlightWithManyMaps(SessionFactoryScope scope) {
		final UUID flightId = persistFlightWithMaps( scope );

		scope.inTransaction( session -> session.remove( session.find( Flight.class, flightId ) ) );

		scope.inTransaction( session -> assertThat(
				session.createSelectionQuery( "select count(*) from Job", Long.class ).getSingleResult()
		).isZero() );
	}

	@Test
	void ordersEachMapDeleteOnlyBeforeTheDeleteOfItsJob(SessionFactoryScope scope) {
		final UUID flightId = persistFlightWithMaps( scope );

		scope.inTransaction( session -> {
			final List<FlushOperationGroup> groups = new ArrayList<>();
			final List<Map.Entry<Object, Object>> references = new ArrayList<>();
			for ( FlightMap map : session.find( Flight.class, flightId ).maps ) {
				final ViewerJob job = (ViewerJob) Hibernate.unproxy( map.viewerJob );
				groups.addAll( deleteGroups( map, session ) );
				groups.addAll( deleteGroups( job, session ) );
				references.add( Map.entry( map.id, job.id ) );
			}

			final Graph graph = new StandardGraphBuilder(
					scope.getSessionFactory().getMappingMetamodel().getConstraintModel(),
					new PlanningOptions( true, true, true, true, IGNORE_UNIQUE_EDGES_IN_CYCLES ),
					session
			).build( groups, DeferrableConstraintMode.DEFAULT );

			final List<Map.Entry<Object, Object>> edges = new ArrayList<>();
			graph.outgoing().values().forEach( nodeEdges -> nodeEdges.forEach(
					edge -> edges.add( Map.entry( entityId( edge.getFrom() ), entityId( edge.getTo() ) ) )
			) );
			assertThat( edges ).containsExactlyInAnyOrderElementsOf( references );
		} );
	}

	private static UUID persistFlightWithMaps(SessionFactoryScope scope) {
		final UUID flightId = UUID.randomUUID();
		scope.inTransaction( session -> {
			final Flight flight = new Flight( flightId );
			session.persist( flight );
			for ( int i = 0; i < MAPS; i++ ) {
				final FlightMap map = new FlightMap( flight, new ViewerJob() );
				flight.maps.add( map );
				session.persist( map.viewerJob );
				session.persist( map );
			}
		} );
		return flightId;
	}

	/// One group per delete, as the flush groups the deletes of tables in a foreign key cycle per entity.
	private static List<FlushOperationGroup> deleteGroups(Object entity, SessionImplementor session) {
		final EntityPersister persister = session.getEntityPersister( null, entity );
		final EntityDeleteAction action = new EntityDeleteAction(
				persister.getIdentifier( entity, session ),
				persister.getValues( entity ),
				null,
				entity,
				persister,
				false,
				session.asEventSource()
		);
		final List<FlushOperationGroup> groups = new ArrayList<>();
		new DeleteDecomposerStandard( persister, session.getFactory() ).decompose(
				action,
				0,
				session,
				null,
				operation -> groups.add( new FlushOperationGroup(
						operation.getTableExpression(),
						operation.getKind(),
						StatementShapeKey.forDelete( operation.getTableExpression(), operation ),
						List.of( operation ),
						false,
						false,
						operation.getOrdinal(),
						operation.getOrigin()
				) )
		);
		return groups;
	}

	private static Object entityId(GroupNode node) {
		return ( (EntityDeleteBindPlan) node.group().operations().get( 0 ).getBindPlan() ).getEntityId();
	}

	@Entity(name = "Flight")
	@Table(name = "flight")
	static class Flight {
		@Id
		UUID id;

		@OneToMany(mappedBy = "flight", cascade = REMOVE)
		List<FlightMap> maps = new ArrayList<>();

		Flight() {
		}

		Flight(UUID id) {
			this.id = id;
		}
	}

	@Entity(name = "FlightMap")
	@Table(name = "map")
	static class FlightMap {
		@Id
		UUID id = UUID.randomUUID();

		@ManyToOne(optional = false)
		Flight flight;

		@OneToOne(cascade = REMOVE, orphanRemoval = true, fetch = LAZY)
		@JoinColumn(name = "viewer_job_id")
		ViewerJob viewerJob;

		FlightMap() {
		}

		FlightMap(Flight flight, ViewerJob viewerJob) {
			this.flight = flight;
			this.viewerJob = viewerJob;
		}
	}

	@Entity(name = "Job")
	@Table(name = "job")
	@Inheritance(strategy = SINGLE_TABLE)
	abstract static class Job {
		@Id
		UUID id = UUID.randomUUID();
	}

	@Entity(name = "ViewerJob")
	static class ViewerJob extends Job {
	}

	/// Never persisted: only adds the `job.map_id` foreign key, which closes the table cycle.
	@Entity(name = "ExportJob")
	static class ExportJob extends Job {
		@ManyToOne(fetch = LAZY)
		@JoinColumn(name = "map_id")
		FlightMap map;
	}
}
