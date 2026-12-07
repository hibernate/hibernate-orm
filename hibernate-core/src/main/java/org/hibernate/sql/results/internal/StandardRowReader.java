package org.hibernate.sql.results.internal;

import java.lang.reflect.Array;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Set;
import java.util.function.Consumer;

import org.hibernate.engine.spi.EntityKey;
import org.hibernate.internal.build.AllowReflection;
import org.hibernate.sql.results.graph.DomainResultAssembler;
import org.hibernate.sql.results.graph.Initializer;
import org.hibernate.sql.results.graph.InitializerData;
import org.hibernate.sql.results.graph.entity.EntityInitializer;
import org.hibernate.sql.results.jdbc.spi.JdbcValuesMappingResolution;
import org.hibernate.sql.results.jdbc.spi.RowProcessingState;
import org.hibernate.sql.results.spi.RowReader;
import org.hibernate.sql.results.spi.RowTransformer;
import org.hibernate.type.descriptor.java.JavaType;

import jakarta.annotation.Nonnull;
import jakarta.annotation.Nullable;

/**
 * @author Steve Ebersole
 */
public class StandardRowReader<T> implements RowReader<T> {
	private final DomainResultAssembler<?>[] resultAssemblers;
	private final Initializer<InitializerData>[] resultInitializers;
	private final InitializerData[] resultInitializersData;
	private final Initializer<InitializerData>[] initializers;
	private final InitializerData[] initializersData;
	private final Initializer<InitializerData>[] sortedForResolveInstance;
	private final InitializerData[] sortedForResolveInstanceData;
	private final boolean hasCollectionInitializers;
	private final @Nullable RowTransformer<T> rowTransformer;
	private final @Nullable Class<T> domainResultJavaType;

	private final ComponentType componentType;
	private final Class<?> resultElementClass;
	private @Nullable EntityInitializer<?>[] mergeInitializers;
	private @Nullable ResultEntityKeys mergeKeys;

	public StandardRowReader(
			JdbcValuesMappingResolution jdbcValuesMappingResolution,
			RowTransformer<T> rowTransformer,
			@Nullable Class<T> domainResultJavaType) {
		this(
				jdbcValuesMappingResolution.getDomainResultAssemblers(),
				jdbcValuesMappingResolution.getResultInitializers(),
				jdbcValuesMappingResolution.getInitializers(),
				jdbcValuesMappingResolution.getSortedForResolveInstance(),
				jdbcValuesMappingResolution.hasCollectionInitializers(),
				rowTransformer,
				domainResultJavaType
		);
	}

	public StandardRowReader(
			DomainResultAssembler<?>[] resultAssemblers,
			Initializer<?>[] resultInitializers,
			Initializer<?>[] initializers,
			Initializer<?>[] sortedForResolveInitializers,
			boolean hasCollectionInitializers,
			RowTransformer<T> rowTransformer,
			@Nullable Class<T> domainResultJavaType) {
		this.resultAssemblers = resultAssemblers;
		this.resultInitializers = (Initializer<InitializerData>[]) resultInitializers;
		this.resultInitializersData = new InitializerData[resultInitializers.length];
		this.initializers = (Initializer<InitializerData>[]) initializers;
		this.initializersData = new InitializerData[initializers.length];
		this.sortedForResolveInstance = (Initializer<InitializerData>[]) sortedForResolveInitializers;
		this.sortedForResolveInstanceData = new InitializerData[sortedForResolveInstance.length];
		this.hasCollectionInitializers = hasCollectionInitializers;
		this.rowTransformer =
				rowTransformer == RowTransformerArrayImpl.instance() && resultAssemblers.length != 1
				|| rowTransformer == RowTransformerStandardImpl.instance()
				|| rowTransformer == RowTransformerSingularReturnImpl.instance() && resultAssemblers.length == 1
					? null
					: rowTransformer;
		this.domainResultJavaType = domainResultJavaType;
		if ( domainResultJavaType == null
				|| domainResultJavaType == Object[].class
				|| domainResultJavaType == Object.class
				|| !domainResultJavaType.isArray()
				|| resultAssemblers.length == 1
				&& domainResultJavaType == resultAssemblers[0].getAssembledJavaType().getJavaTypeClass() ) {
			this.resultElementClass = Object.class;
			this.componentType = ComponentType.OBJECT;
		}
		else {
			this.resultElementClass = domainResultJavaType.getComponentType();
			this.componentType = ComponentType.determineComponentType( domainResultJavaType );
		}
	}

	@Override
	public Class<T> getDomainResultResultJavaType() {
		return domainResultJavaType;
	}

	@Override
	public List<JavaType<?>> getResultJavaTypes() {
		final List<JavaType<?>> javaTypes = new ArrayList<>( resultAssemblers.length );
		for ( var resultAssembler : resultAssemblers ) {
			javaTypes.add( resultAssembler.getAssembledJavaType() );
		}
		return javaTypes;
	}

	@Override
	public int getInitializerCount() {
		return initializers.length;
	}

	@Override
	public @Nullable EntityKey resolveSingleResultEntityKey(RowProcessingState rowProcessingState) {
		final var entityInitializer =
				resultInitializers.length == 0
						? null
						: resultInitializers[0].asEntityInitializer();
		if ( entityInitializer == null ) {
			return null;
		}
		else {
			final var entityKey = entityInitializer.resolveEntityKeyOnly( rowProcessingState );
			finishUpRow();
			return entityKey;
		}
	}

	@Override
	public @Nullable Object resolveResultEntityKeys(@Nonnull RowProcessingState rowProcessingState) {
		EntityKey singleKey = null;
		List<EntityKey> keys = null;
		int count = 0;
		boolean hasEntity = false;
		for ( var resultInitializer : resultInitializers ) {
			final var entityInitializer = resultInitializer.asEntityInitializer();
			if ( entityInitializer != null ) {
				final var entityKey = entityInitializer.resolveEntityKeyOnly( rowProcessingState );
				hasEntity = hasEntity || entityKey != null;
				if ( count == 0 ) {
					singleKey = entityKey;
				}
				else {
					if ( keys == null ) {
						keys = new ArrayList<>( resultInitializers.length );
						keys.add( singleKey );
					}
					keys.add( entityKey );
				}
				count++;
			}
		}
		if ( count > 0 ) {
			finishUpRow();
		}
		// A row with no entity has no fetched collection, and so repeats no other row
		return keys == null ? singleKey : hasEntity ? keys : null;
	}

	@Override
	public boolean hasCollectionInitializers() {
		return hasCollectionInitializers;
	}

	@Override
	public T readRow(RowProcessingState rowProcessingState) {
		coordinateInitializers();
		final T result = getResult( rowProcessingState );
		finishUpRow();
		return result;
	}

	@Override
	public void readCollectionFetchRow(RowProcessingState rowProcessingState) {
		coordinateInitializers();
		finishUpRow();
	}

	@Override
	public boolean readMergedRow(
			RowProcessingState rowProcessingState,
			Set<Object> entityKeys,
			Consumer<T> resultConsumer
	) {
		coordinateInitializers();
		final boolean added = addResultEntityKeys( rowProcessingState, entityKeys );
		if ( added ) {
			resultConsumer.accept( getResult( rowProcessingState ) );
		}
		finishUpRow();
		return added;
	}

	private boolean addResultEntityKeys(RowProcessingState rowProcessingState, Set<Object> entityKeys) {
		if ( mergeInitializers == null ) {
			final List<EntityInitializer<?>> entities = new ArrayList<>();
			for ( var initializer : resultInitializers ) {
				final var entityInitializer = initializer.asEntityInitializer();
				if ( entityInitializer != null ) {
					entities.add( entityInitializer );
				}
			}
			mergeInitializers = entities.toArray( EntityInitializer<?>[]::new );
			if ( mergeInitializers.length > 1 ) {
				mergeKeys = new ResultEntityKeys( mergeInitializers.length );
			}
		}
		if ( mergeInitializers.length == 0 ) {
			return true;
		}
		else if ( mergeInitializers.length == 1 ) {
			final var key = mergeInitializers[0].getEntityKey( rowProcessingState );
			return key == null || entityKeys.add( key );
		}
		else {
			assert mergeKeys != null;
			boolean hasEntity = false;
			for ( int i = 0; i < mergeInitializers.length; i++ ) {
				final var key = mergeInitializers[i].getEntityKey( rowProcessingState );
				mergeKeys.keys[i] = key;
				hasEntity = hasEntity || key != null;
			}
			if ( !hasEntity ) {
				return true;
			}
			else if ( entityKeys.contains( mergeKeys ) ) {
				return false;
			}
			else {
				// The mutable lookup key is never retained by the set.
				entityKeys.add( new ResultEntityKeys( mergeKeys.keys.clone() ) );
				return true;
			}
		}
	}

	private static final class ResultEntityKeys {
		private final EntityKey[] keys;

		private ResultEntityKeys(int size) {
			this( new EntityKey[size] );
		}

		private ResultEntityKeys(EntityKey[] keys) {
			this.keys = keys;
		}

		@Override
		public boolean equals(Object other) {
			return other instanceof ResultEntityKeys that && Arrays.equals( keys, that.keys );
		}

		@Override
		public int hashCode() {
			return Arrays.hashCode( keys );
		}
	}

	@AllowReflection
	@SuppressWarnings("unchecked")
	private T getResult(RowProcessingState rowProcessingState) {
		if ( componentType != ComponentType.OBJECT ) {
			return (T) readPrimitiveRow( rowProcessingState );
		}
		else if ( resultAssemblers.length == 1 && rowTransformer == null ) {
			return (T) resultAssemblers[0].assemble( rowProcessingState );
		}
		else {
			final var resultRow = (Object[]) Array.newInstance( resultElementClass, resultAssemblers.length );
			for ( int i = 0; i < resultAssemblers.length; i++ ) {
				resultRow[i] = resultAssemblers[i].assemble( rowProcessingState );
			}
			return rowTransformer == null
					? (T) resultRow
					: rowTransformer.transformRow( resultRow );
		}
	}

	private Object readPrimitiveRow(RowProcessingState rowProcessingState) {
		// The following is ugly, but unfortunately necessary to not hurt performance.
		// This implementation was micro-benchmarked and discussed with Francesco Nigro,
		// who hinted that using this style instead of the reflective Array.getLength(), Array.set()
		// is easier for the JVM to optimize
		switch ( componentType ) {
			case BOOLEAN:
				final boolean[] resultBooleanRow = new boolean[resultAssemblers.length];
				for ( int i = 0; i < resultAssemblers.length; i++ ) {
					resultBooleanRow[i] = (boolean) resultAssemblers[i].assemble( rowProcessingState );
				}
				return resultBooleanRow;
			case BYTE:
				final byte[] resultByteRow = new byte[resultAssemblers.length];
				for ( int i = 0; i < resultAssemblers.length; i++ ) {
					resultByteRow[i] = (byte) resultAssemblers[i].assemble( rowProcessingState );
				}
				return resultByteRow;
			case CHAR:
				final char[] resultCharRow = new char[resultAssemblers.length];
				for ( int i = 0; i < resultAssemblers.length; i++ ) {
					resultCharRow[i] = (char) resultAssemblers[i].assemble( rowProcessingState );
				}
				return resultCharRow;
			case SHORT:
				final short[] resultShortRow = new short[resultAssemblers.length];
				for ( int i = 0; i < resultAssemblers.length; i++ ) {
					resultShortRow[i] = (short) resultAssemblers[i].assemble( rowProcessingState );
				}
				return resultShortRow;
			case INT:
				final int[] resultIntRow = new int[resultAssemblers.length];
				for ( int i = 0; i < resultAssemblers.length; i++ ) {
					resultIntRow[i] = (int) resultAssemblers[i].assemble( rowProcessingState );
				}
				return resultIntRow;
			case LONG:
				final long[] resultLongRow = new long[resultAssemblers.length];
				for ( int i = 0; i < resultAssemblers.length; i++ ) {
					resultLongRow[i] = (long) resultAssemblers[i].assemble( rowProcessingState );
				}
				return resultLongRow;
			case FLOAT:
				final float[] resultFloatRow = new float[resultAssemblers.length];
				for ( int i = 0; i < resultAssemblers.length; i++ ) {
					resultFloatRow[i] = (float) resultAssemblers[i].assemble( rowProcessingState );
				}
				return resultFloatRow;
			case DOUBLE:
				final double[] resultDoubleRow = new double[resultAssemblers.length];
				for ( int i = 0; i < resultAssemblers.length; i++ ) {
					resultDoubleRow[i] = (double) resultAssemblers[i].assemble( rowProcessingState );
				}
				return resultDoubleRow;
			default:
				throw new AssertionError( "Object should be handled specially" );
		}
	}

	private void finishUpRow() {
		for ( var data : initializersData ) {
			data.setState( Initializer.State.UNINITIALIZED );
		}
	}

	private void coordinateInitializers() {
		for ( int i = 0; i < resultInitializers.length; i++ ) {
			resultInitializers[i].resolveKey( resultInitializersData[i] );
		}
		for ( int i = 0; i < sortedForResolveInstance.length; i++ ) {
			if ( sortedForResolveInstanceData[i].getState() == Initializer.State.KEY_RESOLVED ) {
				sortedForResolveInstance[i].resolveInstance( sortedForResolveInstanceData[i] );
			}
		}
		for ( int i = 0; i < initializers.length; i++ ) {
			if ( initializersData[i].getState() == Initializer.State.RESOLVED ) {
				initializers[i].initializeInstance( initializersData[i] );
			}
		}
	}

	@Override
	public void startLoading(RowProcessingState processingState) {
		for ( int i = 0; i < resultInitializers.length; i++ ) {
			final var initializer = resultInitializers[i];
			initializer.startLoading( processingState );
			resultInitializersData[i] = initializer.getData( processingState );
		}
		for ( int i = 0; i < sortedForResolveInstance.length; i++ ) {
			sortedForResolveInstanceData[i] = sortedForResolveInstance[i].getData( processingState );
		}
		for ( int i = 0; i < initializers.length; i++ ) {
			initializersData[i] = initializers[i].getData( processingState );
		}
	}

	@Override
	public void finishUp(RowProcessingState rowProcessingState) {
		for ( int i = 0; i < initializers.length; i++ ) {
			initializers[i].endLoading( initializersData[i] );
		}
	}

	enum ComponentType {
		BOOLEAN(boolean.class),
		BYTE(byte.class),
		SHORT(short.class),
		CHAR(char.class),
		INT(int.class),
		LONG(long.class),
		FLOAT(float.class),
		DOUBLE(double.class),
		OBJECT(Object.class);

		private final Class<?> componentType;

		ComponentType(Class<?> componentType) {
			this.componentType = componentType;
		}

		public static ComponentType determineComponentType(Class<?> resultType) {
			if ( resultType == boolean[].class) {
				return BOOLEAN;
			}
			else if ( resultType == byte[].class) {
				return BYTE;
			}
			else if ( resultType == short[].class) {
				return SHORT;
			}
			else if ( resultType == char[].class) {
				return CHAR;
			}
			else if ( resultType == int[].class) {
				return INT;
			}
			else if ( resultType == long[].class) {
				return LONG;
			}
			else if ( resultType == float[].class) {
				return FLOAT;
			}
			else if ( resultType == double[].class) {
				return DOUBLE;
			}
			else {
				return OBJECT;
			}
		}

		public Class<?> getComponentType() {
			return componentType;
		}
	}

}
