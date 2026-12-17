package org.hibernate.sql.results.graph;

import java.util.BitSet;

import org.hibernate.Incubating;
import org.hibernate.graph.spi.GraphImplementor;
import org.hibernate.metamodel.model.domain.JpaMetamodel;
import org.hibernate.spi.NavigablePath;
import org.hibernate.type.descriptor.java.JavaType;

/**
 * Marker for all object types that can be part of a result mapping
 * <p>
 * Both {@link DomainResult} and {@link Fetch} are subtypes.
 *
 * @author Steve Ebersole
 */
@Incubating(since = "6.0", group = "result-processing")
@org.hibernate.SPI({ org.hibernate.SPI.Role.USE, org.hibernate.SPI.Role.IMPLEMENT })
public interface DomainResultGraphNode {
	/// This node as a fetch parent, or {@code null} when it cannot own fetches.
	default FetchParent asFetchParent() {
		return null;
	}

	/**
	 * Does this node contain any non-scalar (sub-)results?
	 */
	default boolean containsAnyNonScalarResults() {
		return false;
	}

	/**
	 * Collect the JDBC value indexes used by this domain result that should be cached.
	 */
	@Incubating(since = "6.0", group = "result-processing")
	void collectValueIndexesToCache(BitSet valueIndexes);

	// todo (6.0) : result variable (selection alias)?  - even fetches can have alias

	JavaType<?> getResultJavaType();

	/**
	 * The NavigablePath for this node (if one!).  Certain nodes will not
	 * have a NavigablePath, namely those not associated with a Navigable
	 */
	default NavigablePath getNavigablePath() {
		// by default these nodes would not have a path.  those that do explicitly
		// override this already to return it
		return null;
	}

	default boolean appliesTo(GraphImplementor<?> graphImplementor, JpaMetamodel metamodel){
		return false;
	}

}
