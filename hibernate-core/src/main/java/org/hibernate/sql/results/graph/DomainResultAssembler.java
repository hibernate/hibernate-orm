package org.hibernate.sql.results.graph;

import java.util.function.BiConsumer;
import java.util.function.Consumer;

import org.hibernate.Incubating;
import org.hibernate.sql.results.jdbc.spi.RowProcessingState;
import org.hibernate.type.descriptor.java.JavaType;

import jakarta.annotation.Nullable;

/**
 * Responsible for "assembling" a result for inclusion in the domain query
 * result.  "Assembling" the result basically means building the result object
 * (whatever that means for a specific result type) and returning it for
 * injection into the result "row" currently being processed
 *
 * @see DomainResult#createResultAssembler(InitializerParent, AssemblerCreationState)
 * @see Fetch#createAssembler(InitializerParent, AssemblerCreationState)
 *
 * @author Steve Ebersole
 */
@Incubating(since = "6.0", group = "result-processing")
@org.hibernate.SPI({ org.hibernate.SPI.Role.USE, org.hibernate.SPI.Role.IMPLEMENT, org.hibernate.SPI.Role.SUPPLY })
public interface DomainResultAssembler<J> {
	/**
	 * The main "assembly" contract.  Assemble the result and return it.
	 */
	@Nullable J assemble(RowProcessingState rowProcessingState);

	/**
	 * The JavaType describing the Java type that this assembler
	 * assembles.
	 */
	JavaType<J> getAssembledJavaType();

	/**
	 * This method is used to resolve the assembler's state, i.e. reading the result values,
	 * with some performance optimization when we don't need the result object itself
	 */
	default void resolveState(RowProcessingState rowProcessingState) {
		assemble( rowProcessingState );
	}

	/// Supplies the initializer owned by this assembler, when one is required.
	///
	/// @see Initializer
	@org.hibernate.SPI(org.hibernate.SPI.Role.SUPPLY)
	default @Nullable Initializer<?> getInitializer() {
		return null;
	}

	/**
	 * Invokes the consumer with every initializer part of this assembler that returns {@code true} for
	 * {@link Initializer#isResultInitializer()}.
	 */
	default <X> void forEachResultAssembler(BiConsumer<Initializer<?>, X> consumer, X arg) {
	}

	/// Invokes the consumer with every assembler of a value which a query selects:
	/// with this assembler, unless it makes a new object for each row from the
	/// values of other assemblers, as an instantiation makes one from its
	/// arguments, in which case it invokes the consumer with those assemblers
	/// instead. Two rows of a query select the same values just when each of
	/// these assemblers assembles equal values for the two rows.
	default void forEachSelectedValueAssembler(Consumer<DomainResultAssembler<?>> consumer) {
		consumer.accept( this );
	}

	default boolean isEager() {
		final var initializer = getInitializer();
		return initializer != null && initializer.isEager();
	}

	default boolean hasLazySubInitializers() {
		final var initializer = getInitializer();
		return initializer != null
			&& ( !initializer.isEager() || initializer.hasLazySubInitializers() );
	}

}
