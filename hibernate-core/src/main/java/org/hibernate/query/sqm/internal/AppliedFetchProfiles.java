package org.hibernate.query.sqm.internal;

import java.util.HashSet;
import java.util.Set;

import jakarta.persistence.criteria.Fetch;
import jakarta.persistence.criteria.FetchParent;

import org.hibernate.engine.profile.FetchProfile;
import org.hibernate.engine.spi.LoadQueryInfluencers;
import org.hibernate.metamodel.spi.MappingMetamodelImplementor;
import org.hibernate.query.sqm.tree.spi.from.SqmFrom;
import org.hibernate.query.sqm.tree.spi.select.SqmSelectStatement;
import org.hibernate.query.sqm.tree.spi.select.SqmSelectableNode;
import org.hibernate.sql.results.graph.Fetchable;
import org.hibernate.sql.results.graph.FetchableContainer;
import org.hibernate.query.sqm.tree.spi.domain.SqmPath;

import static org.hibernate.engine.FetchStyle.JOIN;
import static org.hibernate.engine.FetchTiming.IMMEDIATE;
import static org.hibernate.metamodel.mapping.internal.CurrentState.hasHistory;

/**
 * Detects collection joins contributed by fetch profiles to the selected entities.
 */
public final class AppliedFetchProfiles {
	private final MappingMetamodelImplementor metamodel;
	private final Integer maximumFetchDepth;
	private final FetchProfile[] profiles;
	private final LoadQueryInfluencers influencers;
	private final Set<Fetchable> visited = new HashSet<>();

	private AppliedFetchProfiles(LoadQueryInfluencers influencers) {
		this.influencers = influencers;
		final var factory = influencers.getSessionFactory();
		metamodel = factory.getMappingMetamodel();
		maximumFetchDepth = factory.getSessionFactoryOptions().getMaximumFetchDepth();
		profiles = influencers.getEnabledFetchProfileNames().stream()
				.map( factory.getSqlTranslationEngine()::getFetchProfile )
				.toArray( FetchProfile[]::new );
	}

	public static boolean containsCollectionFetches(
			SqmSelectStatement<?> statement, LoadQueryInfluencers influencers) {
		if ( !influencers.hasEnabledFetchProfiles() ) {
			return false;
		}
		final var detector = new AppliedFetchProfiles( influencers );
		final var spec = statement.getQueryPart().getFirstQuerySpec();
		for ( var selection : spec.getSelectClause().getSelectionItems() ) {
			final var javaType = selection.getJavaTypeIfKnown();
			final var entity = javaType == null ? null : detector.metamodel.findEntityDescriptor( javaType );
			if ( entity != null ) {
				SqmFrom<?, ?> selectedFrom = null;
				for ( var root : spec.getFromClause().getRoots() ) {
					selectedFrom = findFrom( root, selection );
					if ( selectedFrom != null ) {
						break;
					}
				}
				if ( detector.containsCollectionFetches(
						entity, selectedFrom, 0, detector.readsCurrentState( selectedFrom ) ) ) {
					return true;
				}
			}
		}
		return false;
	}

	private static SqmFrom<?, ?> findFrom(SqmFrom<?, ?> from, SqmSelectableNode<?> selection) {
		if ( from == selection ) {
			return from;
		}
		for ( var join : from.getSqmJoins() ) {
			final var found = findFrom( join, selection );
			if ( found != null ) {
				return found;
			}
		}
		for ( var treat : from.getSqmTreats() ) {
			final var found = findFrom( treat, selection );
			if ( found != null ) {
				return found;
			}
		}
		return null;
	}

	private boolean containsCollectionFetches(
			FetchableContainer container, FetchParent<?, ?> explicitFetches, int depth, boolean currentState) {
		for ( int i = 0; i < container.getNumberOfFetchables(); i++ ) {
			final var fetchable = container.getFetchable( i );
			final var attribute = fetchable.asAttributeMapping();
			if ( attribute == null || !fetchable.isSelectable() || !visited.add( fetchable ) ) {
				continue;
			}
			try {
				final var declaringEntity = attribute.getDeclaringType().asEntityMappingType();
				if ( influencers.getTemporalIdentifier() != null && !currentState
						&& declaringEntity != null && declaringEntity.getAuditMapping() != null
						&& attribute.getStateArrayPosition() >= 0
						&& declaringEntity.getEntityPersister().isPropertyAuditedExcluded( attribute.getStateArrayPosition() ) ) {
					continue;
				}
				final var explicitFetch = findFetch( explicitFetches, fetchable.getFetchableName() );
				boolean joined = explicitFetch != null;
				var timing = fetchable.getMappedFetchOptions().getTiming();
				if ( explicitFetch != null ) {
					timing = IMMEDIATE;
				}
				else if ( maximumFetchDepth == null || depth < maximumFetchDepth ) {
					for ( var profile : profiles ) {
						final var fetch = profile.getFetchByRole( fetchable.getNavigableRole().getFullPath() );
						if ( fetch != null ) {
							timing = fetch.getTiming();
							joined = timing == IMMEDIATE && ( joined || fetch.getMethod() == JOIN );
						}
					}
				}
				if ( joined && timing == IMMEDIATE && attribute.isPluralAttributeMapping() ) {
					return true;
				}
				final int nextDepth = depth + ( fetchable.incrementFetchDepth() ? 1 : 0 );
				final var embedded = attribute.asEmbeddedAttributeMapping();
				if ( embedded != null ) {
					if ( containsCollectionFetches(
							embedded.getEmbeddableTypeDescriptor(), explicitFetch, nextDepth, currentState ) ) {
						return true;
					}
				}
				else if ( joined && timing == IMMEDIATE ) {
					final var entity = metamodel.findEntityDescriptor( attribute.getJavaType().getJavaTypeClass() );
					if ( entity != null && containsCollectionFetches( entity, explicitFetch, nextDepth,
							currentState || influencers.isAllChangesetsSession() && !hasHistory( entity ) ) ) {
						return true;
					}
				}
			}
			finally {
				visited.remove( fetchable );
			}
		}
		return false;
	}

	private boolean readsCurrentState(SqmFrom<?, ?> from) {
		if ( influencers.isAllChangesetsSession() ) {
			for ( SqmPath<?> path = from; path != null; path = path.getLhs() ) {
				final var entity = metamodel.findEntityDescriptor( path.getJavaType() );
				if ( entity != null && ( !hasHistory( entity )
						|| path.getLhs() == null && entity.getAuditMapping() == null && influencers.isAllRevisions() ) ) {
					return true;
				}
			}
		}
		return false;
	}

	private static Fetch<?, ?> findFetch(FetchParent<?, ?> parent, String name) {
		if ( parent != null ) {
			for ( var fetch : parent.getFetches() ) {
				if ( fetch.getAttribute().getName().equals( name ) ) {
					return fetch;
				}
			}
		}
		return null;
	}
}
