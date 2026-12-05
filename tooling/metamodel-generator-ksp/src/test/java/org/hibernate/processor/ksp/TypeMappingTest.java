package org.hibernate.processor.ksp;

import com.google.devtools.ksp.processing.Resolver;
import com.google.devtools.ksp.processing.SymbolProcessor;
import com.google.devtools.ksp.symbol.KSAnnotated;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

import javax.lang.model.element.Element;
import javax.lang.model.element.ExecutableElement;
import javax.lang.model.element.TypeElement;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.stream.Collectors;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Checks the Java view of a Kotlin class against the class file the Kotlin compiler
 * produces for it. The expectations were taken from {@code javap -p} on the output of
 * Kotlin 2.4.21; the same source is compiled in the integration tests
 * ({@code integration-tests/fixtures/.../signatures/Signatures.kt}).
 */
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class TypeMappingTest {

	private static final String SIGNATURES_KT = """
						package org.example.signatures

						/*
						 * Not mapped: compiled only so that its class file signatures can be compared (javap)
						 * with the Java view the KSP adapter derives, see TypeMappingTest in the processor project.
						 */

						open class Item

						class FinalItem

						abstract class Sample<T : Comparable<T>> {
							var count: Int = 0
							var optionalCount: Int? = null
							var flags: BooleanArray = booleanArrayOf()
							var names: Array<String> = emptyArray()
							var numbers: List<Int> = emptyList()
							var nested: Map<String, List<Item>> = emptyMap()
							val readOnlyNested: Map<String, List<Item>> = emptyMap()
							private var privateList: List<Item> = emptyList()
							lateinit var lateList: List<Item>
							@JvmField var exposedList: List<Item> = emptyList()
							var finalItems: List<FinalItem> = emptyList()
							var suppressed: @JvmSuppressWildcards List<Item> = emptyList()
							var comparator: Comparator<Item>? = null
							var arrayList: ArrayList<Item> = ArrayList()
							var anything: Any? = null
							val readOnly: Long = 0
							var isActive: Boolean = false
							var generic: T? = null
							abstract fun compute(items: List<Item>, vararg codes: String): Map<String, Item>
							fun numbers(vararg values: Int): Int = values.size
							fun nothing() {}
							fun <R : Item> pick(candidates: Collection<R>): R? = null
							fun nullable(value: Double?): Double = value ?: 0.0
							fun usePrivate() = privateList
						}
			""";

	private final Map<String, String> javaView = new TreeMap<>();

	@BeforeAll
	void readJavaViewOfKotlinClass(@TempDir Path workingDirectory) {
		new KspCompilation( workingDirectory )
				.source( "org/example/signatures/Signatures.kt", SIGNATURES_KT )
				.run( environment -> new SymbolProcessor() {
					@Override
					public List<KSAnnotated> process(Resolver resolver) {
						final var model = new KspModel( Set.of() );
						model.beginRound( resolver );
						final TypeElement sample = model.typeElement( "org.example.signatures.Sample" );
						javaView.put( "class", sample + " extends " + sample.getSuperclass()
								+ " typeParameters=" + sample.getTypeParameters()
								+ " bound=" + sample.getTypeParameters().get( 0 ).getBounds() );
						for ( Element member : sample.getEnclosedElements() ) {
							javaView.put( member.getKind() + " " + member.getSimpleName(), describe( member ) );
						}
						return List.of();
					}
				} );
	}

	private static String describe(Element member) {
		final var modifiers = member.getModifiers().stream().map( Object::toString ).sorted().collect( Collectors.joining( " " ) );
		if ( member instanceof ExecutableElement method ) {
			final var parameters = method.getParameters().stream()
					.map( parameter -> parameter.asType().toString() )
					.collect( Collectors.joining( ", " ) );
			return modifiers + " " + method.getReturnType() + " (" + parameters + ")" + ( method.isVarArgs() ? " varargs" : "" );
		}
		return modifiers + " " + member.asType();
	}

	@ParameterizedTest
	@CsvSource(delimiter = '|', value = {
			"class                   | org.example.signatures.Sample extends java.lang.Object typeParameters=[T] bound=[java.lang.Comparable<? super T>]",
			"FIELD count             | private int",
			"FIELD optionalCount     | private java.lang.Integer",
			"FIELD flags             | private boolean[]",
			"FIELD names             | private java.lang.String[]",
			"FIELD numbers           | private java.util.List<java.lang.Integer>",
			"FIELD nested            | private java.util.Map<java.lang.String,? extends java.util.List<? extends org.example.signatures.Item>>",
			"FIELD readOnlyNested    | final private java.util.Map<java.lang.String,java.util.List<org.example.signatures.Item>>",
			"FIELD privateList       | private java.util.List<? extends org.example.signatures.Item>",
			"FIELD lateList          | public java.util.List<? extends org.example.signatures.Item>",
			"FIELD exposedList       | public java.util.List<? extends org.example.signatures.Item>",
			"FIELD finalItems        | private java.util.List<org.example.signatures.FinalItem>",
			"FIELD suppressed        | private java.util.List<org.example.signatures.Item>",
			"FIELD comparator        | private java.util.Comparator<org.example.signatures.Item>",
			"FIELD arrayList         | private java.util.ArrayList<org.example.signatures.Item>",
			"FIELD anything          | private java.lang.Object",
			"FIELD readOnly          | final private long",
			"FIELD isActive          | private boolean",
			"FIELD generic           | private T",
			"METHOD getCount         | final public int ()",
			"METHOD setCount         | final public void (int)",
			"METHOD getOptionalCount | final public java.lang.Integer ()",
			"METHOD setNumbers       | final public void (java.util.List<java.lang.Integer>)",
			"METHOD getNested        | final public java.util.Map<java.lang.String,java.util.List<org.example.signatures.Item>> ()",
			"METHOD setNested        | final public void (java.util.Map<java.lang.String,? extends java.util.List<? extends org.example.signatures.Item>>)",
			"METHOD getLateList      | final public java.util.List<org.example.signatures.Item> ()",
			"METHOD setLateList      | final public void (java.util.List<? extends org.example.signatures.Item>)",
			"METHOD setFinalItems    | final public void (java.util.List<org.example.signatures.FinalItem>)",
			"METHOD getSuppressed    | final public java.util.List<org.example.signatures.Item> ()",
			"METHOD setSuppressed    | final public void (java.util.List<org.example.signatures.Item>)",
			"METHOD getComparator    | final public java.util.Comparator<org.example.signatures.Item> ()",
			"METHOD setArrayList     | final public void (java.util.ArrayList<org.example.signatures.Item>)",
			"METHOD getReadOnly      | final public long ()",
			"METHOD isActive         | final public boolean ()",
			"METHOD setActive        | final public void (boolean)",
			"METHOD getGeneric       | final public T ()",
			"METHOD setGeneric       | final public void (T)",
			"METHOD compute          | abstract public java.util.Map<java.lang.String,org.example.signatures.Item> (java.util.List<? extends org.example.signatures.Item>, java.lang.String[]) varargs",
			"METHOD numbers          | final public int (int[]) varargs",
			"METHOD nothing          | final public void ()",
			"METHOD pick             | final public R (java.util.Collection<? extends R>)",
			"METHOD nullable         | final public double (java.lang.Double)",
			"METHOD usePrivate       | final public java.util.List<org.example.signatures.Item> ()"
	})
	void javaViewMatchesClassFile(String member, String expected) {
		assertEquals( expected, javaView.get( member ), () -> "all members: " + javaView );
	}

	@ParameterizedTest
	@ValueSource(strings = { "METHOD getPrivateList", "METHOD setPrivateList", "METHOD setReadOnly", "METHOD setReadOnlyNested", "METHOD getExposedList", "METHOD setExposedList" })
	void accessorsThatDoNotExistInTheClassFileAreAbsent(String member) {
		assertFalse( javaView.containsKey( member ), () -> member + " should not exist: " + javaView.get( member ) );
	}

	@Test
	void constructorIsPresent() {
		assertTrue( javaView.containsKey( "CONSTRUCTOR <init>" ), () -> "all members: " + javaView );
	}
}
