package org.hibernate.query.sqm.sql.spi;

import java.util.HashMap;
import java.util.Map;

import org.hibernate.metamodel.mapping.EmbeddableValuedModelPart;
import org.hibernate.query.sqm.tree.spi.domain.SqmPath;
import org.hibernate.query.sqm.tree.spi.from.SqmAttributeJoin;
import org.hibernate.query.sqm.tree.spi.from.SqmFrom;
import org.hibernate.spi.NavigablePath;
import org.hibernate.spi.TreatedNavigablePath;
import org.hibernate.sql.ast.spi.creation.SimpleFromClauseAccessImpl;
import org.hibernate.sql.ast.spi.query.from.TableGroup;

import org.jboss.logging.Logger;

/**
 * An index of various FROM CLAUSE resolutions.
 *
 * @author Steve Ebersole
 */
public class FromClauseIndex extends SimpleFromClauseAccessImpl {
	private static final Logger LOG = Logger.getLogger( FromClauseIndex.class );

	private final Map<String, TableGroup> tableGroupByAliasXref = new HashMap<>();

	/**
	 * Holds *explicitly* fetched joins
	 */
	private Map<String, SqmAttributeJoin<?,?>> fetchesByPath;

	public FromClauseIndex(FromClauseIndex parent) {
		super( parent );
	}

	public TableGroup findTableGroup(String alias) {
		return tableGroupByAliasXref.get( alias );
	}

	public void register(SqmPath<?> sqmPath, TableGroup tableGroup) {
		register( sqmPath, tableGroup, null );
	}

	public void register(SqmPath<?> sqmPath, TableGroup tableGroup, NavigablePath identifierForTableGroup) {
		registerTableGroup( sqmPath.getNavigablePath(), tableGroup );
		if ( identifierForTableGroup != null ) {
			registerTableGroup( identifierForTableGroup, tableGroup );
		}

		if ( sqmPath.getExplicitAlias() != null ) {
			final TableGroup previousAliasReg = tableGroupByAliasXref.put( sqmPath.getExplicitAlias(), tableGroup );
			if ( previousAliasReg != null && LOG.isDebugEnabled() ) {
				LOG.debugf(
						"Encountered previous TableGroup registration [%s] for alias: %s",
						previousAliasReg,
						sqmPath.getExplicitAlias()
				);
			}
		}

		if ( sqmPath instanceof SqmAttributeJoin<?,?> sqmJoin ) {
			if ( sqmJoin.isFetched() ) {
				registerJoinFetch( sqmJoin, identifierForTableGroup );
			}
		}
	}

	private void registerJoinFetch(SqmAttributeJoin<?,?> sqmJoin, NavigablePath identifierForTableGroup) {
		if ( fetchesByPath == null ) {
			fetchesByPath = new HashMap<>();
		}
		if ( identifierForTableGroup != null ) {
			fetchesByPath.put( getFetchPath( identifierForTableGroup ), sqmJoin );
		}
		else {
			final NavigablePath navigablePath = sqmJoin.getNavigablePath();
			fetchesByPath.put( getFetchPath( navigablePath ), sqmJoin );
		}
	}

	public boolean isResolved(SqmFrom<?,?> fromElement) {
		return tableGroupMap.containsKey( fromElement.getNavigablePath() )
				|| parent != null && ( (FromClauseIndex) parent ).isResolved( fromElement );
	}

	public SqmAttributeJoin<?,?> findFetchedJoinByPath(NavigablePath path) {
		return fetchesByPath == null ? null : fetchesByPath.get( getFetchPath( path ) );
	}

	private String getFetchPath(NavigablePath path) {
		final var parent = path.getRealParent();
		if ( parent != null
				&& !( path instanceof TreatedNavigablePath )
				&& !( parent instanceof TreatedNavigablePath ) ) {
			final var tableGroup = findTableGroup( parent );
			if ( tableGroup != null && tableGroup.getModelPart() instanceof EmbeddableValuedModelPart ) {
				// An embeddable join refers to the same value as the unaliased path used
				// to fetch its owner. Entity and collection join aliases remain significant.
				return getFetchPath( parent ) + "." + path.getLocalName();
			}
		}
		return path.getIdentifierForTableGroup();
	}
}
