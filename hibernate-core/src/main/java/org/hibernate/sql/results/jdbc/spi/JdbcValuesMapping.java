package org.hibernate.sql.results.jdbc.spi;

import java.util.List;

import org.hibernate.LockMode;
import org.hibernate.engine.spi.SessionFactoryImplementor;
import org.hibernate.sql.results.graph.DomainResult;
import org.hibernate.sql.ast.spi.query.select.SqlSelection;

/**
 * The "resolved" form of {@link JdbcValuesMappingProducer} providing access
 * to resolved JDBC results ({@link SqlSelection}) descriptors and resolved
 * domain results ({@link DomainResult}) descriptors.
 *
 * @see JdbcValuesMappingProducer#resolve
 * @see JdbcValuesMappingProducer#resolve(JdbcValuesMetadata, org.hibernate.engine.spi.LoadQueryInfluencers, SessionFactoryImplementor)
 *
 * @author Steve Ebersole
 */
@org.hibernate.SPI({ org.hibernate.SPI.Role.USE, org.hibernate.SPI.Role.IMPLEMENT, org.hibernate.SPI.Role.SUPPLY })
public interface JdbcValuesMapping {
	/**
	 * The JDBC selection descriptors.  Used to read ResultSet values and build
	 * the "JDBC values array"
	 */
	List<SqlSelection> getSqlSelections();

	int getRowSize();

	/// Position of the hidden original-row identifier, or {@code -1} when none is needed.
	/// When the identifier comprises several values, the position of the first of them.
	///
	/// @see #getResultRowIdentifierPositions()
	default int getResultRowIdentifierPosition() {
		for ( var selection : getSqlSelections() ) {
			if ( selection.isResultRowIdentifier() ) {
				return selection.getValuesArrayPosition();
			}
		}
		return -1;
	}

	/// Positions of the values which together identify the original row, or an
	/// empty array when none is needed.
	default int[] getResultRowIdentifierPositions() {
		return getSqlSelections().stream()
				.filter( SqlSelection::isResultRowIdentifier )
				.mapToInt( SqlSelection::getValuesArrayPosition )
				.toArray();
	}

	/**
	 * Mapping from value index to cache index.
	 */
	int[] getValueIndexesToCacheIndexes();

	/**
	 * The size of the row for caching.
	 */
	int getRowToCacheSize();

	List<DomainResult<?>> getDomainResults();

	/// Resolves and supplies the assembler and initializer plan.
	///
	/// @see JdbcValuesMappingResolution
	@org.hibernate.SPI(org.hibernate.SPI.Role.SUPPLY)
	JdbcValuesMappingResolution resolveAssemblers(SessionFactoryImplementor sessionFactory);

	LockMode determineDefaultLockMode(String alias, LockMode defaultLockMode);

}
