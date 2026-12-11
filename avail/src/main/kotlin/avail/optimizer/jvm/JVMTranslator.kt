/*
 * JVMTranslator.kt
 * Copyright © 1993-2022, The Avail Foundation, LLC.
 * All rights reserved.
 *
 * Redistribution and use in source and binary forms, with or without
 * modification, are permitted provided that the following conditions are met:
 *
 * * Redistributions of source code must retain the above copyright notice, this
 *   list of conditions and the following disclaimer.
 *
 * * Redistributions in binary form must reproduce the above copyright notice,
 *   this list of conditions and the following disclaimer in the documentation
 *   and/or other materials provided with the distribution.
 *
 * * Neither the name of the copyright holder nor the names of the contributors
 *   may be used to endorse or promote products derived set this software
 *   without specific prior written permission.
 *
 * THIS SOFTWARE IS PROVIDED BY THE COPYRIGHT HOLDERS AND CONTRIBUTORS "AS IS"
 * AND ANY EXPRESS OR IMPLIED WARRANTIES, INCLUDING, BUT NOT LIMITED TO, THE
 * IMPLIED WARRANTIES OF MERCHANTABILITY AND FITNESS FOR A PARTICULAR PURPOSE
 * ARE DISCLAIMED. IN NO EVENT SHALL THE COPYRIGHT HOLDER OR CONTRIBUTORS BE
 * LIABLE FOR ANY DIRECT, INDIRECT, INCIDENTAL, SPECIAL, EXEMPLARY, OR
 * CONSEQUENTIAL DAMAGES (INCLUDING, BUT NOT LIMITED TO, PROCUREMENT OF
 * SUBSTITUTE GOODS OR SERVICES; LOSS OF USE, DATA, OR PROFITS; OR BUSINESS
 * INTERRUPTION) HOWEVER CAUSED AND ON ANY THEORY OF LIABILITY, WHETHER IN
 * CONTRACT, STRICT LIABILITY, OR TORT (INCLUDING NEGLIGENCE OR OTHERWISE)
 * ARISING IN ANY WAY OUT OF THE USE OF THIS SOFTWARE, EVEN IF ADVISED OF THE
 * POSSIBILITY OF SUCH DAMAGE.
 */
package avail.optimizer.jvm

import avail.AvailRuntimeSupport
import avail.AvailThread
import avail.descriptor.functions.ContinuationDescriptor.Companion.createDummyContinuationMethod
import avail.descriptor.functions.RegisterDumpDescriptor
import avail.descriptor.representation.A_Atom.Companion.atomName
import avail.descriptor.representation.A_BasicObject
import avail.descriptor.representation.A_Bundle.Companion.message
import avail.descriptor.representation.A_Continuation
import avail.descriptor.representation.A_Number.Companion.extractLong
import avail.descriptor.representation.A_RawFunction
import avail.descriptor.representation.A_RawFunction.Companion.methodName
import avail.descriptor.representation.A_RegisterDump
import avail.descriptor.representation.A_String
import avail.descriptor.representation.A_String.Companion.asNativeString
import avail.descriptor.representation.A_Tuple.Companion.tupleSize
import avail.descriptor.representation.A_Type
import avail.descriptor.representation.AvailObject
import avail.descriptor.representation.NilDescriptor.Companion.nil
import avail.descriptor.types.CompiledCodeTypeDescriptor.Companion.mostGeneralCompiledCodeType
import avail.descriptor.types.FunctionTypeDescriptor.Companion.mostGeneralFunctionType
import avail.descriptor.types.PrimitiveTypeDescriptor.Types
import avail.descriptor.types.TupleTypeDescriptor.Companion.stringType
import avail.interpreter.JavaLibrary.bitCastDoubleToLongMethod
import avail.interpreter.JavaLibrary.bitCastLongToDoubleMethod
import avail.interpreter.JavaLibrary.getClassLoader
import avail.interpreter.JavaLibrary.javaBoxLongMethod
import avail.interpreter.JavaLibrary.javaUnboxDoubleMethod
import avail.interpreter.JavaLibrary.longAdderIncrement
import avail.interpreter.execution.Interpreter
import avail.interpreter.execution.Interpreter.Companion.log
import avail.interpreter.levelOne.L1Chunk.DefaultEntryPoint
import avail.interpreter.levelOne.L1Disassembler
import avail.interpreter.levelOne.L1Operation
import avail.interpreter.levelTwo.Chunk
import avail.interpreter.levelTwo.L2Instruction
import avail.interpreter.levelTwo.L2JVMChunk
import avail.interpreter.levelTwo.L2OperandDispatcher
import avail.interpreter.levelTwo.operand.L2ArbitraryConstantOperand
import avail.interpreter.levelTwo.operand.L2CommentOperand
import avail.interpreter.levelTwo.operand.L2ConstantOperand
import avail.interpreter.levelTwo.operand.L2FloatImmediateOperand
import avail.interpreter.levelTwo.operand.L2IntImmediateOperand
import avail.interpreter.levelTwo.operand.L2Operand
import avail.interpreter.levelTwo.operand.L2PcOperand
import avail.interpreter.levelTwo.operand.L2PcVectorOperand
import avail.interpreter.levelTwo.operand.L2ReadBoxedOperand
import avail.interpreter.levelTwo.operand.L2ReadBoxedVectorOperand
import avail.interpreter.levelTwo.operand.L2ReadFloatOperand
import avail.interpreter.levelTwo.operand.L2ReadFloatVectorOperand
import avail.interpreter.levelTwo.operand.L2ReadIntOperand
import avail.interpreter.levelTwo.operand.L2ReadIntVectorOperand
import avail.interpreter.levelTwo.operand.L2ReadMixedVectorOperand
import avail.interpreter.levelTwo.operand.L2ReadOperand
import avail.interpreter.levelTwo.operand.L2WriteBoxedOperand
import avail.interpreter.levelTwo.operand.L2WriteBoxedVectorOperand
import avail.interpreter.levelTwo.operand.L2WriteFloatOperand
import avail.interpreter.levelTwo.operand.L2WriteIntOperand
import avail.interpreter.levelTwo.operand.TypeRestriction
import avail.interpreter.levelTwo.operation.L2_ADD_UNDER_FROZEN_FRAME
import avail.interpreter.levelTwo.operation.L2_CREATE_CONTINUATION
import avail.interpreter.levelTwo.operation.L2_ENTER_FREEZE
import avail.interpreter.levelTwo.operation.L2_ENTER_L2_CHUNK
import avail.interpreter.levelTwo.operation.L2_JUMP
import avail.interpreter.levelTwo.operation.L2_SAVE_ALL_AND_PC_TO_INT
import avail.interpreter.levelTwo.register.BOXED_KIND
import avail.interpreter.levelTwo.register.FLOAT_KIND
import avail.interpreter.levelTwo.register.INTEGER_KIND
import avail.interpreter.levelTwo.register.L2BoxedRegister
import avail.interpreter.levelTwo.register.L2Register
import avail.interpreter.levelTwo.register.RegisterKind
import avail.interpreter.primitive.FreezePrimitiveContext
import avail.interpreter.primitive.Isolated
import avail.interpreter.primitive.Primitive
import avail.interpreter.primitive.PrimitiveContext
import avail.optimizer.L2BasicBlock
import avail.optimizer.L2ControlFlowGraph
import avail.optimizer.L2ControlFlowGraphVisualizer
import avail.optimizer.L2Optimizer
import avail.optimizer.PostPhiData
import avail.optimizer.StackReifier
import avail.optimizer.jvm.CheckedField.Companion.staticField
import avail.performance.Statistic
import avail.performance.StatisticReport.FINAL_JVM_TRANSLATION_TIME
import avail.utility.Strings.traceFor
import java.io.IOException
import java.io.UncheckedIOException
import java.nio.charset.StandardCharsets
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.Paths
import java.util.IdentityHashMap
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.LongAdder
import java.util.function.Consumer
import java.util.logging.Level
import java.util.regex.Matcher
import java.util.regex.Pattern
import javax.annotation.Nonnull
import javax.annotation.Nullable
import kotlin.io.path.writeText
import kotlin.math.max
import org.objectweb.asm.ClassReader
import org.objectweb.asm.ClassVisitor
import org.objectweb.asm.ClassWriter
import org.objectweb.asm.ClassWriter.COMPUTE_FRAMES
import org.objectweb.asm.Label
import org.objectweb.asm.MethodVisitor
import org.objectweb.asm.Opcodes
import org.objectweb.asm.Opcodes.AALOAD
import org.objectweb.asm.Opcodes.ACC_FINAL
import org.objectweb.asm.Opcodes.ACC_PRIVATE
import org.objectweb.asm.Opcodes.ACC_PUBLIC
import org.objectweb.asm.Opcodes.ACC_STATIC
import org.objectweb.asm.Opcodes.ACONST_NULL
import org.objectweb.asm.Opcodes.ALOAD
import org.objectweb.asm.Opcodes.ARETURN
import org.objectweb.asm.Opcodes.ASM9
import org.objectweb.asm.Opcodes.ASTORE
import org.objectweb.asm.Opcodes.ATHROW
import org.objectweb.asm.Opcodes.BIPUSH
import org.objectweb.asm.Opcodes.CHECKCAST
import org.objectweb.asm.Opcodes.DCONST_0
import org.objectweb.asm.Opcodes.DCONST_1
import org.objectweb.asm.Opcodes.DUP
import org.objectweb.asm.Opcodes.FCONST_0
import org.objectweb.asm.Opcodes.FCONST_1
import org.objectweb.asm.Opcodes.FCONST_2
import org.objectweb.asm.Opcodes.GETSTATIC
import org.objectweb.asm.Opcodes.GOTO
import org.objectweb.asm.Opcodes.I2L
import org.objectweb.asm.Opcodes.ICONST_0
import org.objectweb.asm.Opcodes.ICONST_1
import org.objectweb.asm.Opcodes.ICONST_2
import org.objectweb.asm.Opcodes.ICONST_3
import org.objectweb.asm.Opcodes.ICONST_4
import org.objectweb.asm.Opcodes.ICONST_5
import org.objectweb.asm.Opcodes.ICONST_M1
import org.objectweb.asm.Opcodes.IFEQ
import org.objectweb.asm.Opcodes.IFGE
import org.objectweb.asm.Opcodes.IFGT
import org.objectweb.asm.Opcodes.IFLE
import org.objectweb.asm.Opcodes.IFLT
import org.objectweb.asm.Opcodes.IFNE
import org.objectweb.asm.Opcodes.IFNONNULL
import org.objectweb.asm.Opcodes.IFNULL
import org.objectweb.asm.Opcodes.IF_ACMPEQ
import org.objectweb.asm.Opcodes.IF_ACMPNE
import org.objectweb.asm.Opcodes.IF_ICMPEQ
import org.objectweb.asm.Opcodes.IF_ICMPGE
import org.objectweb.asm.Opcodes.IF_ICMPGT
import org.objectweb.asm.Opcodes.IF_ICMPLE
import org.objectweb.asm.Opcodes.IF_ICMPLT
import org.objectweb.asm.Opcodes.IF_ICMPNE
import org.objectweb.asm.Opcodes.ILOAD
import org.objectweb.asm.Opcodes.ISTORE
import org.objectweb.asm.Opcodes.L2I
import org.objectweb.asm.Opcodes.LCONST_0
import org.objectweb.asm.Opcodes.LCONST_1
import org.objectweb.asm.Opcodes.PUTSTATIC
import org.objectweb.asm.Opcodes.RETURN
import org.objectweb.asm.Opcodes.SIPUSH
import org.objectweb.asm.Opcodes.V11
import org.objectweb.asm.Type
import org.objectweb.asm.tree.ClassNode

/**
 * A [JVMTranslator] converts the instructions of a single optimized
 * [L2ControlFlowGraph] into a generated subclass of [L2JVMChunk] in a naive
 * fashion.  Instruction selection is optimized, but no other optimizations are
 * attempted; all significant optimizations should occur on the
 * [control&#32;flow&#32;graph][L2ControlFlowGraph] before it is translated.
 * Translation produces the class's bytes, which [instantiate] loads, creating
 * the chunk.
 *
 * @author Todd L Smith &lt;todd@availlang.org&gt;
 *
 * @property code
 *   The source [L1&#32;code][A_RawFunction].
 * @property chunkName
 *   The descriptive (non-unique) name of this chunk.
 * @property sourceFileName
 *   The optional name of the source file associated with the new class.  Use
 *   `null` if no such file exists.
 * @property controlFlowGraph
 *   The [L2ControlFlowGraph] containing the instructions that are translated to
 *   JVM bytecodes.
 *
 * @constructor
 * Construct a new `JVMTranslator` to translate the specified array of
 * [L2Instruction]s to a [L2JVMChunk].
 *
 * @param code
 *   The source [L1&#32;code][A_RawFunction].
 * @param chunkName
 *   The descriptive (non-unique) name of the chunk being translated.
 * @param sourceFileName
 *   The name of the Avail source file that produced the [code]. Use `null`
 *   if no such file exists.
 * @param controlFlowGraph
 *   The [L2ControlFlowGraph] which produced the sequence of instructions.
 * @param instructions
 *   The source [L2Instruction]s to translate to JVM bytecodes.
 */
@Suppress(
	"PARAMETER_NAME_CHANGED_ON_OVERRIDE",
	"UNUSED_PARAMETER",
	"MemberVisibilityCanBePrivate")
class JVMTranslator constructor(
	val code: A_RawFunction,
	private val chunkName: String,
	private val sourceFileName: String?,
	private val controlFlowGraph: L2ControlFlowGraph,
	private val instructions: List<L2Instruction>,
	private val instrumentBranches: Boolean)
{
	/**
	 * The [ClassWriter] responsible for writing the [L2JVMChunk] subclass.  The
	 * `ClassWriter` is configured to automatically compute stack map frames and
	 * method limits (e.g., stack depths).
	 */
	val classNode = ClassNode(ASM9)

	/**
	 * The name of the generated class, as computed by [prepareOutputDirectory].
	 */
	val className: String

	/**
	 * The internal name of the generated class.
	 */
	val classInternalName: String

	/**
	 * The directory into which this class's debug files are written, mirroring
	 * its package under [baseDirectoryForGraphs].
	 */
	private val outputDirectory: Path
		get() = outputDirectoryFor(classInternalName)

	/**
	 * The name shared by this class's debug files, before their extensions.
	 * It is the class's simple name.
	 */
	private val outputBaseName: String
		get() = classInternalName.substringAfterLast('/')

	/** The class file bytes that are produced. */
	private var classBytes: ByteArray? = null

	/**
	 * A map from each offset of [entry&#32;points][L2Instruction.isEntryPoint]
	 * into the [Chunk], to their [Label].
	 */
	private val entryPoints = mutableMapOf<Int, Label>()

	/**
	 * A map from each offset of [entry&#32;points][L2Instruction.isEntryPoint]
	 * into the [Chunk] to the [RegisterDumpLayout] of the live registers
	 * that are restored from an [A_RegisterDump] during re-entry.  This all
	 * gets set up during generation of the preceding
	 * [L2_SAVE_ALL_AND_PC_TO_INT].
	 *
	 * During initial generation and optimization of the [L2ControlFlowGraph],
	 * the edge from the [L2_SAVE_ALL_AND_PC_TO_INT] to its [L2_ENTER_L2_CHUNK]
	 * is treated as an immediate jump, but during JVM translation, the former
	 * instruction captures the live registers into an [A_RegisterDump] and the
	 * latter instruction restores them.
	 */
	val entryPointLiveInfo = mutableMapOf<Int, RegisterDumpLayout>()

	/**
	 * A map from the offset of each [L2_ENTER_FREEZE] to the
	 * [RegisterDumpLayout] of the registers that are live along the
	 * [freeze][L2_CREATE_CONTINUATION.freeze] edge leading to it.  The
	 * [L2_CREATE_CONTINUATION] saves them into the room reserved after the
	 * registers saved by the [L2_SAVE_ALL_AND_PC_TO_INT], and the
	 * [L2_ENTER_FREEZE] restores them.  This is set up by [prepare].
	 */
	val freezeDumpLayouts = mutableMapOf<Int, RegisterDumpLayout>()

	/**
	 * A map from each [L2_SAVE_ALL_AND_PC_TO_INT] whose register dump feeds an
	 * [L2_CREATE_CONTINUATION] with a [freeze][L2_CREATE_CONTINUATION.freeze]
	 * edge, to the [DumpReservation] it makes when it creates the dump, so the
	 * latter has room to save the freeze subgraph's registers.  This is set
	 * up by [prepare].
	 */
	val freezeReservations =
		mutableMapOf<L2Instruction, DumpReservation>()

	/**
	 * The [L2BasicBlock]s reachable from an [L2_ENTER_FREEZE], which are
	 * translated into the [Chunk.freeze] method rather than the
	 * [Chunk.runChunk] method.  This is set up by [prepare].
	 */
	private val freezeBlocks = mutableSetOf<L2BasicBlock>()

	/**
	 * A map from each offset at which the [Chunk.freeze] method can
	 * start, to its [Label].  These are the [L2_ENTER_FREEZE] instructions,
	 * and when [debugNicerJavaDecompilation] is set, the start of each block
	 * in [freezeBlocks].
	 */
	private val freezeEntryPoints = mutableMapOf<Int, Label>()

	/**
	 * Whether the [Chunk.freeze] method is being generated.  It has
	 * no [Interpreter], so [loadInterpreter] is forbidden while this is set,
	 * and code that would use the interpreter only as an optimization, such
	 * as its recycling pool for boxed integers, should do without it.
	 */
	var isGeneratingFreeze = false
		private set

	/** The current [MethodVisitor] being generated. */
	lateinit var method : MethodVisitor private set

	/**
	 * Where a group of registers is saved in an [A_RegisterDump]: the boxed
	 * registers in consecutive object slots starting after [objectBase], and
	 * the int registers followed by the float registers in consecutive long
	 * slots starting after [longBase].
	 *
	 * @property objectBase
	 *   The number of object slots that precede this group's.
	 * @property longBase
	 *   The number of long slots that precede this group's.
	 * @property boxed
	 *   The boxed registers, in the order they're saved.
	 * @property ints
	 *   The int registers, in the order they're saved.
	 * @property floats
	 *   The float registers, in the order they're saved after the [ints].
	 */
	class RegisterDumpLayout(
		val objectBase: Int,
		val longBase: Int,
		val boxed: List<L2BoxedRegister>,
		val ints: List<L2Register<*>>,
		val floats: List<L2Register<*>>)
	{
		/** The registers saved in long slots, ints first, then floats. */
		val longRegisters get() = ints + floats

		/** The number of object slots this group occupies. */
		val objectCount get() = boxed.size

		/** The number of long slots this group occupies. */
		val longCount get() = ints.size + floats.size

		/** Whether this group has no registers. */
		val isEmpty get() = objectCount == 0 && longCount == 0
	}

	/**
	 * The room that an [L2_SAVE_ALL_AND_PC_TO_INT] reserves in its register
	 * dump, after the registers it saves, for the registers that the freeze
	 * subgraph of an [L2_CREATE_CONTINUATION] it feeds will save there.
	 *
	 * @property objectCount
	 *   The number of extra object slots to reserve.
	 * @property longCount
	 *   The number of extra long slots to reserve.
	 */
	class DumpReservation(val objectCount: Int, val longCount: Int)

	/**
	 * Answer the [RegisterDumpLayout] of the registers live along the given
	 * edge, placed after the given numbers of object and long slots.
	 *
	 * @param edge
	 *   The [L2PcOperand] whose [liveness][L2PcOperand.liveness] says which
	 *   registers to save.
	 * @param objectBase
	 *   The number of object slots that precede the layout's.
	 * @param longBase
	 *   The number of long slots that precede the layout's.
	 * @return
	 *   The [RegisterDumpLayout].
	 */
	fun registerDumpLayout(
		edge: L2PcOperand,
		objectBase: Int,
		longBase: Int
	): RegisterDumpLayout
	{
		val registers = edge.liveness!!.registers
			.sortedBy(L2Register<*>::finalIndex)
			.distinctBy(::localNumberFromRegister)
		return RegisterDumpLayout(
			objectBase,
			longBase,
			registers.filterIsInstance<L2BoxedRegister>(),
			registers.filter { it.kind == INTEGER_KIND },
			registers.filter { it.kind == FLOAT_KIND })
	}

	/**
	 * With an [A_RegisterDump] on the stack, generate code to save the
	 * registers of the given [RegisterDumpLayout] into its slots, leaving the
	 * register dump on the stack.  The slots must have been reserved when the
	 * dump was created.
	 *
	 * @param layout
	 *   Which registers to save, and where.
	 */
	fun saveRegistersIntoDump(layout: RegisterDumpLayout)
	{
		layout.boxed.forEachIndexed { i, register ->
			// :: [dump]
			intConstant(layout.objectBase + i + 1)
			loadRegister(register)
			generateCall(RegisterDumpDescriptor.storeDumpedObjectMethod)
		}
		layout.longRegisters.forEachIndexed { i, register ->
			// :: [dump]
			intConstant(layout.longBase + i + 1)
			loadRegisterAsLong(register)
			generateCall(RegisterDumpDescriptor.storeDumpedLongMethod)
		}
		// :: [dump]
	}

	/**
	 * With an [A_RegisterDump] on the stack, generate code to restore the
	 * registers of the given [RegisterDumpLayout] from its slots, consuming
	 * the register dump.
	 *
	 * @param layout
	 *   Which registers to restore, and from where.
	 */
	fun restoreRegistersFromDump(layout: RegisterDumpLayout)
	{
		var countdown = layout.objectCount + layout.longCount
		if (countdown == 0)
		{
			method.visitInsn(Opcodes.POP)
			return
		}
		layout.boxed.forEachIndexed { i, register ->
			if (--countdown > 0)
			{
				// :: [dump, dump]
				method.visitInsn(Opcodes.DUP)
			}
			intConstant(layout.objectBase + i + 1)
			generateCall(A_RegisterDump.extractDumpedObjectAtMethod)
			method.visitVarInsn(
				BOXED_KIND.jvmStoreInstruction,
				localNumberFromRegister(register))
			// :: [dump], or [] on last use
		}
		layout.longRegisters.forEachIndexed { i, register ->
			if (--countdown > 0)
			{
				// :: [dump, dump]
				method.visitInsn(Opcodes.DUP)
			}
			intConstant(layout.longBase + i + 1)
			generateCall(A_RegisterDump.extractDumpedLongAtMethod)
			if (register.kind == FLOAT_KIND)
			{
				generateCall(bitCastLongToDoubleMethod)
			}
			// Int registers hold the dumped long directly.
			method.visitVarInsn(
				register.kind.jvmStoreInstruction,
				localNumberFromRegister(register))
			// :: [dump], or [] on last use
		}
		assert(countdown == 0)
	}

	/**
	 * Generate a push of the given int or float register's value as a `long`,
	 * as it's saved in an [A_RegisterDump].  An int register already holds a
	 * `long`, and a float register's `double` is converted to its bits.
	 *
	 * @param register
	 *   The int or float [L2Register] to push.
	 */
	fun loadRegisterAsLong(register: L2Register<*>)
	{
		when (register.kind)
		{
			INTEGER_KIND -> loadLongRegister(register)
			FLOAT_KIND ->
			{
				loadRegister(register)
				generateCall(bitCastDoubleToLongMethod)
			}
			else -> throw AssertionError("Not an int or float register")
		}
	}

	/**
	 * With an [A_Continuation] on the stack, generate code to write the given
	 * values into its frame slots, leaving the continuation on the stack.
	 *
	 * @param slotReads
	 *   Pairs of one-based frame slot indices and the boxed reads whose values
	 *   to write there.
	 */
	fun frameAtPutAll(slotReads: List<Pair<Int, L2ReadBoxedOperand>>)
	{
		// :: [continuation]
		slotReads.chunked(6).forEach { batch ->
			batch.forEach { (slotIndex, read) ->
				intConstant(slotIndex)
				load(read)
			}
			// Each method answers the continuation, to simplify stack
			// handling.
			generateCall(
				when (batch.size)
				{
					1 -> AvailObject.frameAtPutMethod
					2 -> AvailObject.frameAtPut2Method
					3 -> AvailObject.frameAtPut3Method
					4 -> AvailObject.frameAtPut4Method
					5 -> AvailObject.frameAtPut5Method
					else -> AvailObject.frameAtPut6Method
				})
			// :: [continuation]
		}
	}

	/**
	 * When a [JVMTranslator] is a receiver, this accesses the restrioction of a
	 * read by navigating to the instruction, its block, and its [PostPhiData],
	 * then uses that to get to the final restriction.
	 */
	val L2ReadOperand<*>.restriction: TypeRestriction
		get()
		{
			val read = this
			instruction.basicBlock().postPhiData!!.run {
				return read.restriction
			}
		}

	val L2ReadOperand<*>.type: A_Type
		get() = restriction.type

	/**
	 * We're at a point where reification has been requested.  A [StackReifier]
	 * has already been stashed in the [Interpreter], and already-popped calls
	 * may have already queued actions in the reifier, to be executed in reverse
	 * order.
	 *
	 * First, we stash the live registers in a bogus continuation that will
	 * resume at the specified target ([onReification]'s target), which must be
	 * an [L2_ENTER_L2_CHUNK]. Then we create an action to invoke that
	 * continuation, and push that action onto the current StackReifier's action
	 * stack. Finally, we exit with the current reifier. When the
	 * [L2_ENTER_L2_CHUNK] is reached later, it will restore the registers and
	 * continue constructing the real continuation, with the knowledge that the
	 * [Interpreter.getReifiedContinuation] represents the caller.
	 *
	 * @param onReification
	 *   Where to jump to after everything below this frame has been fully
	 *   reified.
	 */
	fun generateReificationPreamble(
		onReification: L2PcOperand)
	{
		loadInterpreter()
		// :: [interpreter]
		load(Interpreter.currentReifierField)
		// :: [reifier]
		loadInterpreter()
		// :: [reifier, interpreter]
		load(Interpreter.interpreterFunctionField)
		// :: [reifier, fn]
		onReification.run {
			createAndPushRegisterDump(DefaultEntryPoint.RESUME)
		}
		// :: [reifier, fn, dump]
		loadInterpreter()
		// :: [reifier, fn, dump, interpreter]
		load(Interpreter.chunkField)
		// :: [reifier, fn, dump, chunk]
		intConstant(onReification.offset())
		// :: [reifier, fn, dump, chunk, offset]
		generateCall(createDummyContinuationMethod)
		// :: [reifier, dummyContinuation]
		// Push an action to the current StackReifier which will run the dummy
		// continuation.
		generateCall(StackReifier.pushContinuationActionMethod)
		// :: []
		// Return null to continue reification.
		method.visitInsn(ACONST_NULL)
		method.visitInsn(ARETURN)
	}

	/**
	 * A `LiteralAccessor` aggregates means of accessing a literal [Object] in
	 * various contexts.
	 *
	 * @author Todd L Smith &lt;todd@availlang.org&gt;
	 *
	 * @property classLoaderIndex
	 *   The index into the [JVMChunkClassLoader]'s
	 *   [literals][JVMChunkClassLoader.literals] array at which the
	 *   corresponding literal is located, or [invalidIndex] if no slot is
	 *   required.
	 * @property fieldName
	 *   The name of the `private static final` field of the generated
	 *   [L2JVMChunk] subclass in which the corresponding AvailObject is
	 *   located, or `null` if no field is required.
	 * @property getter
	 *   The [Consumer] that generates an access of the literal when
	 *   [evaluated][Consumer.accept].
	 * @property setter
	 *   The [Consumer] that generates storage of the literal when
	 *   [evaluated][Consumer.accept], or `null` if no such facility is
	 *   required. The generated code assumes that the value to install is on
	 *   top of the stack.
	 *
	 * @constructor
	 * Construct a new `LiteralAccessor`.
	 *
	 * @param classLoaderIndex
	 *   The index into the [JVMChunkClassLoader]'s
	 *   [literals][JVMChunkClassLoader.literals] array at which the
	 *   corresponding [literal][AvailObject] is located, or [invalidIndex] if
	 *   no slot is required.
	 * @param fieldName
	 *   The name of the `private static final` field of the generated
	 *   [L2JVMChunk] subclass in which the corresponding [literal][AvailObject]
	 *   is located, or `null` if no field is required.
	 * @param getter
	 *   The function that generates an access of the literal when evaluated.
	 * @param setter
	 *   The function that generates storage of the literal when evaluated, or
	 *   `null` if no such facility is required. The generated code assumes that
	 *   the value to install is on top of the stack.
	 */
	class LiteralAccessor constructor(
		val classLoaderIndex: Int,
		val fieldName: String?,
		val getter: (MethodVisitor) -> Unit,
		val setter: ((MethodVisitor) -> Unit)?)
	{
		override fun toString(): String =
			"Field: $fieldName ($classLoaderIndex)"

		companion object
		{
			/**
			 * A sentinel value of [classLoaderIndex] that represents no slot
			 * is needed in the [JVMChunkClassLoader]'s
			 * [literals][JVMChunkClassLoader.literals] array.
			 */
			const val invalidIndex = -1
		}
	}

	/**
	 * The [literals][Object] used by the chunk's instructions that must be
	 * embedded into the translated [L2JVMChunk], mapped to their
	 * [accessors][LiteralAccessor].
	 */
	val literals = mutableMapOf<Any, LiteralAccessor>()

	/**
	 * The start of the method being generated (runChunk or freeze), where the
	 * offset is used to jump to the start of the control flow graph, or the
	 * specified entry point.
	 */
	var methodHead = Label()
		private set

	/**
	 * An entry point near the end of the method being generated, which jumps
	 * back to the [methodHead] for the purpose of performing a jump to a
	 * specified L2 offset without having the Fernflower Java decompiler
	 * produce tons of spurious nested blocks, breaks, and duplicated code.
	 * It's not very good.
	 */
	var jumper = Label()
		private set

	/**
	 * The [L2PcOperand]'s encapsulated program counters, mapped to their
	 * [labels][Label].
	 */
	val labels: MutableMap<Int, Label> = mutableMapOf()

	/**
	 * The offset of each block that consists of nothing but an [L2_JUMP],
	 * mapped to the offset that the jump leads to.  The optimizer keeps such a
	 * block when its post-phi data records something that the edges into it
	 * do not (doc/Optimization/Level_Two/Post_phi_data.md §Jump-only blocks),
	 * but at run time it does nothing, so [labelFor] sends jumps straight past
	 * it.
	 * Chains of such blocks cannot form a cycle, since every backward jump
	 * leads to code that checks for interrupts.
	 */
	private val trampolineTargets = mutableMapOf<Int, Int>()

	/**
	 * Answer the [Label] for the specified [L2Instruction]
	 * [offset][L2Instruction.offset], skipping any blocks that consist of
	 * nothing but a jump.
	 *
	 * @param offset
	 *   The offset.
	 * @return
	 *   The requested `Label`.
	 */
	fun labelFor(offset: Int): Label
	{
		var target = offset
		while (true)
		{
			target = trampolineTargets[target] ?: break
		}
		return labels[target]!!
	}

	/**
	 * The mapping of registers to locals, partitioned by kind.
	 *
	 * The [L2Register]s used by the [Chunk], mapped to their JVM local
	 * indices.
	 */
	val locals = RegisterKind.associate { mutableMapOf<Int, Int>() }

	/**
	 * Answer the next JVM local. The initial value is chosen to skip over the
	 * Category-1 receiver and Category-1 [Interpreter] formal parameters.
	 */
	private var nextLocal = 3

	/**
	 * Answer the next JVM local for use within generated code produced by
	 * [generateRunChunk].
	 *
	 * @param type
	 *   The [type][Type] of the local.
	 * @return
	 *   A JVM local.
	 */
	fun nextLocal(type: Type): Int
	{
		assert(type !== Type.VOID_TYPE)
		val local = nextLocal
		nextLocal += type.size
		return local
	}

	/**
	 * A local variable has just ended scope.  Ensure it was the most recently
	 * allocated local, and deallocate the slot(s) that were used for it.
	 *
	 * @param
	 *   The slot index of the most recently allocated JVM local.
	 * @param type
	 *   The [type][Type] of that local.
	 */
	fun endLocal(localNumber: Int, type: Type)
	{
		nextLocal -= type.size
		assert(nextLocal == localNumber)
	}

	/**
	 * Answer the JVM local number for this register.  This is the position
	 * within the actual JVM stack frame layout.
	 *
	 * @param register
	 *   The [L2Register]
	 * @return
	 *   Its position in the JVM frame.
	 */
	fun localNumberFromRegister(register: L2Register<*>): Int =
		locals[register.kind]!![register.finalIndex]!!

	/**
	 * Generate a load of the local associated with the specified [L2Register].
	 *
	 * @param read
	 *   An [L2ReadOperand] providing the value to push.
	 */
	fun load(read: L2ReadOperand<*>)
	{
		loadRegister(read.register())
	}

	/**
	 * Generate a load of the local associated with the specified [L2Register].
	 *
	 * @param register
	 *   A bound `L2Register`.
	 */
	fun loadRegister(register: L2Register<*>)
	{
		if (register.isConstant)
		{
			register.kind.run {
				jvmLoadConstant(register.constant!!)
			}
		}
		else
		{
			method.visitVarInsn(
				register.kind.jvmLoadInstruction,
				localNumberFromRegister(register))
			if (register.kind == INTEGER_KIND)
			{
				// Int registers hold longs, but consumers expect an int.
				method.visitInsn(L2I)
			}
		}
	}

	/**
	 * Generate a store into the local associated with the specified
	 * [L2Register]. The value to be stored should already be on top of the
	 * stack and correctly typed.
	 *
	 * @param register
	 *   A bound `L2Register`.
	 */
	fun store(register: L2Register<*>)
	{
		if (register.kind == INTEGER_KIND)
		{
			// Int registers hold longs.  Widen the int, sign-extending it.
			method.visitInsn(I2L)
		}
		method.visitVarInsn(
			register.kind.jvmStoreInstruction,
			localNumberFromRegister(register))
	}

	/**
	 * Generate a load of the given int register as a Java `long`, without
	 * narrowing it.  Int registers are 64-bit JVM locals holding sign-extended
	 * ints, so a consumer that works in `long` can use the value directly.
	 *
	 * @param read
	 *   An [L2ReadOperand] of an int register to push.
	 */
	fun loadLong(read: L2ReadOperand<*>)
	{
		loadLongRegister(read.register())
	}

	/**
	 * Generate a load of the given int register as a Java `long`.  See
	 * [loadLong].
	 *
	 * @param register
	 *   A bound int `L2Register`.
	 */
	fun loadLongRegister(register: L2Register<*>)
	{
		assert(register.kind == INTEGER_KIND)
		if (register.isConstant)
		{
			method.visitLdcInsn(register.constant!!.extractLong)
		}
		else
		{
			method.visitVarInsn(
				Opcodes.LLOAD,
				localNumberFromRegister(register))
		}
	}

	/**
	 * Generate a store of the `long` on top of the stack into the local of the
	 * given int register.  The value must already be a sign-extended int, or
	 * otherwise in the range that the register is meant to hold.
	 *
	 * @param register
	 *   A bound int `L2Register`.
	 */
	fun storeLong(register: L2Register<*>)
	{
		assert(register.kind == INTEGER_KIND)
		method.visitVarInsn(
			Opcodes.LSTORE,
			localNumberFromRegister(register))
	}

	/** Generate a write to the specified [CheckedField]. */
	fun store(checkedField: CheckedField)
	{
		checkedField.generateWrite(this)
	}

	/** Generate a call to the specified [CheckedMethod]. */
	fun generateCall(checkedMethod: CheckedMethod)
	{
		checkedMethod.generateCall(this)
	}

	/**
	 * Convert the [A_String] into a suitable suffix for a symbolic static
	 * constant name in Java decompilation and the debugger.
	 */
	private fun tidy(string: A_String): String =
		tidy(string.asNativeString())

	/**
	 * Convert the [String] into a suitable suffix for a symbolic static
	 * constant name in Java decompilation and the debugger.
	 */
	private fun tidy(string: String): String
	{
		val trimmed =
			if (string.length > 50) string.take(40) + "…"
			else string
		return buildString {
			trimmed.forEach { c ->
				@Suppress("SpellCheckingInspection")
				when (c)
				{
					'.' -> append("dot")
					';' -> append("semicolon")
					'[' -> append("opensquare")
					'/' -> append("slash")
					'\\' -> append("backslash")
					in '\u0000'..'\u0020' -> append("__")
					else -> append(c)
				}
			}
		}
	}

	/**
	 * The next unallocated index into the [JVMChunkClassLoader]'s
	 * [literals][JVMChunkClassLoader.literals] array at which a
	 * [literal][AvailObject] will be stored.
	 */
	private var nextClassLoaderIndex = 0

	/**
	 * Emit code to load the literal onto the stack.  If this literal has not
	 * yet been used, a static field is created, and arrangements are made to
	 * set it up during class initialization.  This is accomplished by storing
	 * an [Array] of objects in the [JVMChunkClassLoader] instance, and having
	 * the class initializer read it and write to each static field.
	 *
	 * @param value
	 *   The actual literal value to push.  Unboxed forms of [Int] and [Double]
	 *   have their own separate methods, since objectweb provides automatic
	 *   constant tracking for those.
	 */
	fun loadLiteralObject(
		value: Any)
	{
		val accessor = literals.computeIfAbsent(value) { constant: Any ->
			// Choose an index and name for the literal.
			val index = nextClassLoaderIndex++
			var name: String = when
			{
				value is Primitive -> value.name
				value is LongAdder -> "COUNTER"
				value.javaClass.isArray ->
					"ARRAY_${value.javaClass.componentType.simpleName}"
				value !is AvailObject -> value.javaClass.simpleName
				value.isInstanceOf(stringType) && value.tupleSize > 0 ->
					"STRING_${tidy(value.asNativeString())}"
				value.isInstanceOfKind(Types.ATOM()) ->
					"ATOM_${tidy(value.atomName)}"
				value.isInstanceOfKind(Types.MESSAGE_BUNDLE()) ->
					"BUNDLE_${tidy(value.message.atomName)}"
				value.isInstanceOfKind(mostGeneralFunctionType) ->
					"FUNCTION_${tidy(value.code().methodName)}"
				value.isInstanceOfKind(mostGeneralCompiledCodeType()) ->
					"CODE_${tidy(value.methodName)}"
				else -> "literal_" + value.makeShared().typeTag.shorterName
			}
			name += "_$index"
			val type: Class<*> = constant.javaClass
			// Generate a field that will hold the literal at runtime.
			val field = classNode.visitField(
				ACC_PRIVATE or ACC_STATIC or ACC_FINAL,
				name,
				Type.getDescriptor(type),
				null,
				null)
			field.visitAnnotation(
				Type.getDescriptor(Nonnull::class.java), true)
			field.visitEnd()
			LiteralAccessor(
				index,
				name,
				{ method: MethodVisitor ->
					method.visitFieldInsn(
						GETSTATIC,
						classInternalName,
						name,
						Type.getDescriptor(type))
				},
				{ method: MethodVisitor ->
					method.visitTypeInsn(
						CHECKCAST,
						Type.getInternalName(type))
					method.visitFieldInsn(
						PUTSTATIC,
						classInternalName,
						name,
						Type.getDescriptor(type))
				})
		}
		accessor.getter(method)
	}


	/**
	 * Throw an [UnsupportedOperationException]. It is never valid to treat an
	 * [L2Operand] as a JVM literal, so this method is marked as [Deprecated] to
	 * protect against code cloning and refactoring errors by a programmer.
	 *
	 * @param operand
	 *   Unused.
	 */
	@Deprecated("L2Operands should not be captured as literals")
	fun loadLiteralObject(operand: L2Operand)
	{
		throw UnsupportedOperationException()
	}

	/**
	 * Throw an [UnsupportedOperationException]. It is never valid to treat an
	 * [L2Register] as a Java literal, so this method is marked as [Deprecated]
	 * to protect against code cloning and refactoring errors by a programmer.
	 *
	 * @param reg
	 *   Unused.
	 */
	@Deprecated("L2Registers should not be captured as literals")
	fun loadLiteralObject(reg: L2Register<*>?)
	{
		throw UnsupportedOperationException()
	}

	/**
	 * Prepare for JVM translation.
	 */
	fun prepare()
	{
		// Find the freeze subgraphs, which are translated into the freeze
		// method instead of runChunk.
		val freezeWork = instructions
			.filterIsInstance<L2_ENTER_FREEZE>()
			.mapTo(mutableListOf()) { it.basicBlock() }
		while (freezeWork.isNotEmpty())
		{
			val block = freezeWork.removeLast()
			if (freezeBlocks.add(block))
			{
				block.successorEdges().mapTo(freezeWork) { it.targetBlock() }
			}
		}
		freezeBlocks.forEach { block ->
			block.predecessorEdges().forEach { edge ->
				assert(edge.instruction.basicBlock() in freezeBlocks
					|| edge.instruction is L2_CREATE_CONTINUATION
						&& block.instructions()[0] is L2_ENTER_FREEZE)
				{
					"Freeze subgraph block ${block.name()} is reachable " +
						"from outside the freeze subgraph"
				}
			}
		}
		val preparer = JVMTranslationPreparer()
		instructions.forEach { instruction ->
			val isFreeze = instruction.basicBlock() in freezeBlocks
			var include = when (isFreeze)
			{
				true -> instruction is L2_ENTER_FREEZE
				false -> instruction.isEntryPoint
			}
			if (debugNicerJavaDecompilation && !include)
			{
				// Normally we only keep L2_ENTER_L2_CHUNK entry points in the
				// main switch, but when debugNicerJavaDecompilation is true,
				// we include every basic block's first instruction for extra
				// clarity.
				include =
					instruction.offset == instruction.basicBlock().offset()
			}
			if (include)
			{
				val label = Label()
				when (isFreeze)
				{
					true -> freezeEntryPoints[instruction.offset] = label
					false -> entryPoints[instruction.offset] = label
				}
				labels[instruction.offset] = label
			}
			if (instruction is L2_JUMP
				&& instruction.basicBlock().instructions().size == 1)
			{
				trampolineTargets[instruction.offset] =
					instruction.target.offset()
			}
			instruction.operands.forEach { it.dispatchOperand(preparer) }
		}
		// Lay out where each freeze subgraph's registers go in the register
		// dump, after the registers saved by the L2_SAVE_ALL_AND_PC_TO_INTs
		// that may have created it.  When code splitting has given the
		// creation several save-alls, which may save different registers, the
		// freeze registers go after the most that any of them saves, and each
		// reserves room up to there, leaving a few slots unused in the dumps of
		// those that save fewer.
		instructions.forEach { instruction ->
			if (instruction !is L2_CREATE_CONTINUATION) return@forEach
			val edge = instruction.freeze.edges.singleOrNull()
				?: return@forEach
			val savedBySaveAll = saveAllsFeeding(instruction).associateWith {
				registerDumpLayout(it.reference, 0, 0)
			}
			val objectBase = savedBySaveAll.values.maxOf { it.objectCount }
			val longBase = savedBySaveAll.values.maxOf { it.longCount }
			val layout = registerDumpLayout(edge, objectBase, longBase)
			freezeDumpLayouts[edge.offset()] = layout
			savedBySaveAll.forEach { (saveAll, saved) ->
				assert(saveAll !in freezeReservations)
				freezeReservations[saveAll] = DumpReservation(
					objectBase - saved.objectCount + layout.objectCount,
					longBase - saved.longCount + layout.longCount)
			}
		}
	}

	/**
	 * Answer every [L2_SAVE_ALL_AND_PC_TO_INT] whose register dump the given
	 * [L2_CREATE_CONTINUATION] may use.  The latter is reached only by
	 * following the former's
	 * [ifFallThrough][L2_SAVE_ALL_AND_PC_TO_INT.ifFallThrough] edges, perhaps
	 * through some jumps.  There is usually one, but code splitting can give
	 * each copy of a reification entry point its own save-all, all falling
	 * through to the same creation.
	 *
	 * @param create
	 *   The [L2_CREATE_CONTINUATION].
	 * @return
	 *   The [L2_SAVE_ALL_AND_PC_TO_INT]s that may have created its register
	 *   dump.
	 */
	private fun saveAllsFeeding(
		create: L2_CREATE_CONTINUATION
	): Set<L2_SAVE_ALL_AND_PC_TO_INT>
	{
		val saveAlls = mutableSetOf<L2_SAVE_ALL_AND_PC_TO_INT>()
		val visited = mutableSetOf<L2BasicBlock>()
		val toVisit = mutableListOf(create.basicBlock())
		while (toVisit.isNotEmpty())
		{
			val block = toVisit.removeLast()
			if (!visited.add(block)) continue
			block.predecessorEdges().forEach { edge ->
				when (val predecessor = edge.instruction)
				{
					is L2_SAVE_ALL_AND_PC_TO_INT -> saveAlls.add(predecessor)
					else ->
					{
						assert(predecessor is L2_JUMP)
						toVisit.add(predecessor.basicBlock())
					}
				}
			}
		}
		assert(saveAlls.isNotEmpty())
		return saveAlls
	}

	/**
	 * A `JVMTranslationPreparer` acts upon its enclosing [JVMTranslator] and an
	 * [L2Operand] to map [L2Register]s to JVM [locals][nextLocal], map
	 * [literals][AvailObject] to `private static final` fields, and map
	 * [program&#32;counters][L2PcOperand] to [Label]s.
	 *
	 * @author Todd L Smith &lt;todd@availlang.org&gt;
	 */
	internal inner class JVMTranslationPreparer : L2OperandDispatcher
	{
		override fun doOperand(operand: L2CommentOperand) { }

		override fun doOperand(operand: L2ConstantOperand) { }

		override fun doOperand(operand: L2IntImmediateOperand) { }

		override fun doOperand(operand: L2FloatImmediateOperand) { }

		override fun doOperand(operand: L2ArbitraryConstantOperand<*>) { }

		override fun doOperand(operand: L2PcOperand)
		{
			labels.computeIfAbsent(operand.offset()) { Label() }
		}

		override fun doOperand(operand: L2ReadIntOperand)
		{
			if (operand.isConstantRead) return
			locals[INTEGER_KIND]!!.computeIfAbsent(
				operand.register().finalIndex) { nextLocal(Type.LONG_TYPE) }
		}

		override fun doOperand(operand: L2ReadFloatOperand)
		{
			if (operand.isConstantRead) return
			locals[FLOAT_KIND]!!.computeIfAbsent(
				operand.register().finalIndex
			) { nextLocal(Type.DOUBLE_TYPE) }
		}

		override fun doOperand(operand: L2ReadBoxedOperand)
		{
			if (operand.isConstantRead) return
			locals[BOXED_KIND]!!.computeIfAbsent(
				operand.register().finalIndex
			) { nextLocal(Type.getType(AvailObject::class.java)) }
		}

		override fun doOperand(vector: L2ReadBoxedVectorOperand)
		{
			vector.elements.forEach(::doOperand)
		}

		override fun doOperand(vector: L2ReadIntVectorOperand)
		{
			vector.elements.forEach(::doOperand)
		}

		override fun doOperand(vector: L2ReadFloatVectorOperand)
		{
			vector.elements.forEach(::doOperand)
		}

		override fun doOperand(vector: L2ReadMixedVectorOperand)
		{
			vector.elements.forEach { it.dispatchOperand(this) }
		}

		override fun doOperand(operand: L2WriteIntOperand)
		{
			locals[INTEGER_KIND]!!.computeIfAbsent(
				operand.register().finalIndex
			) { nextLocal(Type.LONG_TYPE) }
		}

		override fun doOperand(operand: L2WriteFloatOperand)
		{
			locals[FLOAT_KIND]!!.computeIfAbsent(
				operand.register().finalIndex
			) { nextLocal(Type.DOUBLE_TYPE) }
		}

		override fun doOperand(operand: L2WriteBoxedOperand)
		{
			locals[BOXED_KIND]!!.computeIfAbsent(
				operand.register().finalIndex
			) { nextLocal(Type.getType(AvailObject::class.java)) }
		}

		override fun doOperand(vector: L2WriteBoxedVectorOperand)
		{
			vector.elements.forEach(::doOperand)
		}

		override fun doOperand(operand: L2PcVectorOperand)
		{
			operand.edges.forEach(::doOperand)
		}
	}

	/**
	 * Dump a trace of the specified [exception][Throwable] to an appropriately
	 * named file.
	 *
	 * @param e
	 *   The exception.
	 * @return
	 *   The absolute path of the resultant file, or `null` if the file could
	 *   not be written.
	 */
	private fun dumpTraceToFile(e: Throwable): String? =
		try
		{
			val dir = outputDirectory
			Files.createDirectories(dir)
			val traceFile = dir.resolve("$outputBaseName.trace")
			// Make the trace file potentially *much* smaller by truncating the
			// empty space reserved for per-instruction stack and locals to 5
			// spaces each.
			val trace = traceFor(e).replace(
				" {6,}".toRegex(), "     ")
			val buffer = StandardCharsets.UTF_8.encode(trace)
			val bytes = ByteArray(buffer.limit())
			buffer[bytes]
			Files.write(traceFile, bytes)
			traceFile.toAbsolutePath().toString()
		}
		catch (x: IOException)
		{
			log(
				Interpreter.loggerDebugJVM,
				Level.WARNING,
				"unable to write trace for failed generated class {0}",
				classInternalName)
			null
		}

	/**
	 * Finish visiting the [MethodVisitor] by calling [MethodVisitor.visitMaxs]
	 * and then [visitEnd][MethodVisitor.visitEnd]. If [debugJVM] is `true`,
	 * then an attempt will be made to write out a trace file.
	 */
	@Suppress("SpellCheckingInspection")
	private fun finishMethod()
	{
		// These are useless formalisms to close the open method context, which
		// had no effect at the time of writing (2021.08.20). But they are still
		// required for canonical correctness, and the library might change.
		method.visitMaxs(0, 0)
		method.visitEnd()
	}

	/**
	 * Generate the `static` initializer of the target [L2JVMChunk] subclass.
	 * The static initializer is responsible for moving any of the
	 * [literals][JVMChunkClassLoader.literals] of the subclass's
	 * [JVMChunkClassLoader] into appropriate `private static final` fields.
	 */
	fun generateStaticInitializer()
	{
		method = classNode.visitMethod(
			ACC_STATIC or ACC_PUBLIC,
			"<clinit>",
			Type.getMethodDescriptor(Type.VOID_TYPE),
			null,
			null)
		method.visitCode()
		// :: «generated L2JVMChunk».class.getClassLoader()
		method.visitLdcInsn(Type.getType("L$classInternalName;"))
		generateCall(getClassLoader)
		method.visitTypeInsn(
			CHECKCAST,
			Type.getInternalName(JVMChunkClassLoader::class.java))
		val rawAccessors = literals.values.toMutableList()
		rawAccessors.sortBy { it.classLoaderIndex }
		val accessors =
			rawAccessors.filter {
				accessor: LiteralAccessor -> accessor.setter !== null
			}
		if (accessors.isNotEmpty())
		{
			// :: «generated L2JVMChunk».class.getClassLoader().literals
			method.visitInsn(DUP)
			load(JVMChunkClassLoader.literalsField)
			val limit = accessors.size
			accessors.forEachIndexed { i, accessor ->
				// :: literal_«i» =
				// ::     («typeof(literal_«i»)») literals[«i»];
				if (i < limit - 1)
				{
					method.visitInsn(DUP)
				}
				intConstant(accessor.classLoaderIndex)
				method.visitInsn(AALOAD)
				accessor.setter!!(method)
			}
		}
		// :: «generated L2JVMChunk».class.getClassLoader().literals = null;
		method.visitInsn(ACONST_NULL)
		store(JVMChunkClassLoader.literalsField)
		method.visitInsn(RETURN)
		finishMethod()
	}

	/**
	 * Generate access of the receiver (i.e., `this`).
	 */
	fun loadReceiver()
	{
		method.visitVarInsn(ALOAD, receiverLocal())
	}

	/**
	 * Generate access to the JVM local for the [Interpreter] formal parameter
	 * of a generated implementation of [L2JVMChunk.runChunk].  The
	 * [freeze][Chunk.freeze] method has no interpreter.
	 */
	fun loadInterpreter()
	{
		assert(!isGeneratingFreeze) {
			"The freeze method of $chunkName has no interpreter"
		}
		method.visitVarInsn(ALOAD, interpreterLocal())
	}

	/**
	 * Generate access to the JVM local for the continuation formal parameter
	 * of a generated implementation of [Chunk.freeze].
	 * It starts as the continuation being frozen, and each
	 * [L2_ADD_UNDER_FROZEN_FRAME] replaces it with the frame it slides
	 * beneath, so it always holds the outermost frame built so far.
	 */
	fun loadFrozenContinuation()
	{
		assert(isGeneratingFreeze)
		method.visitVarInsn(ALOAD, frozenContinuationLocal())
	}

	/**
	 * Generate a store of the continuation on top of the JVM stack into the
	 * local that [loadFrozenContinuation] reads, making it the outermost frame
	 * built so far by the [Chunk.freeze] method.
	 */
	fun storeFrozenContinuation()
	{
		assert(isGeneratingFreeze)
		method.visitVarInsn(ASTORE, frozenContinuationLocal())
	}

	/**
	 * Generate access to the [PrimitiveContext] in which to run an
	 * [Isolated] primitive: the [Interpreter] in [L2JVMChunk.runChunk], or the
	 * [FreezePrimitiveContext] in the [freeze][Chunk.freeze]
	 * method, which has no interpreter.
	 */
	fun loadPrimitiveContext()
	{
		when (isGeneratingFreeze)
		{
			true -> loadLiteralObject(FreezePrimitiveContext)
			false -> loadInterpreter()
		}
	}

	/** Generate a read from the specified [CheckedField]. */
	fun load(checkedField: CheckedField)
	{
		checkedField.generateRead(this)
	}

	/**
	 * Answer the JVM local for the `offset` formal parameter of a generated
	 * implementation of [L2JVMChunk.runChunk].
	 *
	 * @return
	 *   The `offset` formal parameter local.
	 */
	fun offsetLocal(): Int = 2

	/**
	 * Emit the effect of loading a constant `int`.
	 *
	 * @param value
	 *   The `int`.
	 */
	fun intConstant(value: Int)
	{
		when (value)
		{
			-1 -> method.visitInsn(ICONST_M1)
			0 -> method.visitInsn(ICONST_0)
			1 -> method.visitInsn(ICONST_1)
			2 -> method.visitInsn(ICONST_2)
			3 -> method.visitInsn(ICONST_3)
			4 -> method.visitInsn(ICONST_4)
			5 -> method.visitInsn(ICONST_5)
			in Byte.MIN_VALUE..Byte.MAX_VALUE ->
				method.visitIntInsn(BIPUSH, value)
			in Short.MIN_VALUE..Short.MAX_VALUE ->
				method.visitIntInsn(SIPUSH, value)
			else -> method.visitLdcInsn(value)
		}
	}

	/**
	 * Emit the effect of loading a constant `long`.
	 *
	 * @param value
	 *   The `long`.
	 */
	fun longConstant(value: Long)
	{
		when (value)
		{
			0L -> method.visitInsn(LCONST_0)
			1L -> method.visitInsn(LCONST_1)
			in Int.MIN_VALUE..Int.MAX_VALUE ->
			{
				intConstant(value.toInt())
				// Emit a conversion, so that we end up with a long on the
				// stack.
				method.visitInsn(I2L)
			}
			// This should emit an ldc2_w instruction, whose result type
			// is long; no conversion instruction is required.
			else -> method.visitLdcInsn(value)
		}
	}

	/**
	 * Emit the effect of loading a constant `float`.
	 *
	 * @param value
	 *   The `float`.
	 */
	@Suppress("unused")
	fun floatConstant(value: Float)
	{
		when (value)
		{
			0.0f -> method.visitInsn(FCONST_0)
			1.0f -> method.visitInsn(FCONST_1)
			2.0f -> method.visitInsn(FCONST_2)
			// This should emit an ldc instruction, whose result type is float;
			// no conversion instruction is required.
			else -> method.visitLdcInsn(value)
		}
	}

	/**
	 * Emit the effect of loading a constant `double`.
	 *
	 * @param value
	 *   The `double`.
	 */
	fun doubleConstant(value: Double)
	{
		when (value)
		{
			0.0 -> method.visitInsn(DCONST_0)
			1.0 -> method.visitInsn(DCONST_1)
			// This should emit an ldc2_w instruction, whose result type is
			// double; no conversion instruction is required.
			else -> method.visitLdcInsn(value)
		}
	}

	/**
	 * Emit code to store each of the values from the [L2ReadBoxedOperand]s into
	 * a new array. Leave the new array on top of the stack.
	 *
	 * @param readOperands
	 *   The [L2ReadBoxedOperand]s holding values to put in the array.
	 * @param arrayClass
	 *   The element type of the new array.
	 */
	fun objectArray(
		readOperands: List<L2ReadBoxedOperand>,
		arrayClass: Class<out A_BasicObject>)
	{
		objectArrayFromRegisters(readOperands.map { it.register() }, arrayClass)
	}


	/**
	 * Emit code to store each of the [L2Register]s, boxing into *Java* boxed
	 * values as needed, into a new array. Leave the new array on top of the
	 * stack.
	 *
	 * @param registers
	 *   The [L2Register]s holding values to put in the array, boxing into
	 *   *Java* boxed values if needed.
	 */
	fun arbitraryValueArrayFromRegisters(
		registers: List<L2Register<*>>)
	{
		val size = registers.size
		if (size == 0)
		{
			load(emptyArrayOfObjectField)
			return
		}
		intConstant(size)
		method.visitTypeInsn(
			Opcodes.ANEWARRAY,
			Type.getInternalName(Any::class.java))
		registers.forEachIndexed { i, register ->
			method.visitInsn(Opcodes.DUP)
			intConstant(i)
			when (register.kind)
			{
				INTEGER_KIND ->
				{
					loadLongRegister(register)
					generateCall(javaBoxLongMethod)
				}
				FLOAT_KIND ->
				{
					loadRegister(register)
					generateCall(javaUnboxDoubleMethod)
				}
				else -> loadRegister(register)
			}
			method.visitInsn(Opcodes.AASTORE)
		}
	}

	/**
	 * Emit code to store each of the [L2BoxedRegister]s into a new array. Leave
	 * the new array on top of the stack.
	 *
	 * @param registers
	 *   The [L2BoxedRegister]s holding values to put in the array.
	 * @param arrayClass
	 *   The element type of the new array.
	 */
	fun objectArrayFromRegisters(
		registers: List<L2BoxedRegister>,
		arrayClass: Class<out A_BasicObject>)
	{
		val size = registers.size
		val factory = when (size)
		{
			0 ->
			{
				load(L2JVMChunk.noObjectsField)
				return
			}
			1 -> L2JVMChunk.createObjectArray1Method
			2 -> L2JVMChunk.createObjectArray2Method
			3 -> L2JVMChunk.createObjectArray3Method
			4 -> L2JVMChunk.createObjectArray4Method
			5 -> L2JVMChunk.createObjectArray5Method
			else ->
			{
				intConstant(size)
				method.visitTypeInsn(
					Opcodes.ANEWARRAY,
					Type.getInternalName(arrayClass))
				registers.forEachIndexed { i, register ->
					method.visitInsn(Opcodes.DUP)
					intConstant(i)
					loadRegister(register)
					method.visitInsn(Opcodes.AASTORE)
				}
				return
			}
		}
		for (local in registers)
		{
			loadRegister(local)
		}
		generateCall(factory)
	}

	/**
	 * Answer the JVM branch [opcode][Opcodes] with the reversed sense.
	 *
	 * @param opcode
	 *   The JVM opcode, e.g., [Opcodes.IFEQ], that decides between the two
	 *   branch targets.
	 * @return
	 *   The branch opcode with the reversed sense.
	 */
	@Suppress("SpellCheckingInspection")
	fun reverseOpcode(opcode: Int): Int =
		when (opcode)
		{
			IFEQ -> IFNE
			IFNE -> IFEQ
			IFLT -> IFGE
			IFLE -> IFGT
			IFGE -> IFLT
			IFGT -> IFLE
			IF_ICMPEQ -> IF_ICMPNE
			IF_ICMPNE -> IF_ICMPEQ
			IF_ICMPLT -> IF_ICMPGE
			IF_ICMPLE -> IF_ICMPGT
			IF_ICMPGE -> IF_ICMPLT
			IF_ICMPGT -> IF_ICMPLE
			IF_ACMPEQ -> IF_ACMPNE
			IF_ACMPNE -> IF_ACMPEQ
			IFNULL -> IFNONNULL
			IFNONNULL -> IFNULL
			else -> throw AssertionError("bad opcode ($opcode)")
		}

	/**
	 * Emit code to unconditionally branch to the specified
	 * [program&#32;counter][L2PcOperand].  Skip if the edge indicates it
	 * follows the operand's owning instruction.
	 *
	 * @param operand
	 *   The [L2PcOperand] that specifies the branch target.
	 */
	fun jumpOrFallThrough(
		operand: L2PcOperand)
	{
		// If the jump target is the very next instruction, then don't emit a
		// jump at all; just fall through.
		if (operand.offset() != operand.instruction.offset + 1)
		{
			jump(operand)
		}
	}

	/**
	 * Emit code to unconditionally branch to the specified
	 * [program&#32;counter][L2PcOperand].
	 *
	 * @param operand
	 *   The [L2PcOperand] that specifies the branch target.
	 */
	fun jump(
		operand: L2PcOperand)
	{
		jump(operand.targetBlock())
	}

	/**
	 * Emit code to unconditionally branch to the specified [L2BasicBlock].
	 *
	 * @param target
	 *   The [L2BasicBlock] to jump to.
	 */
	fun jump(
		target: L2BasicBlock)
	{
		val pc = target.offset()
		if (debugNicerJavaDecompilation)
		{
			intConstant(pc)
			method.visitVarInsn(ISTORE, offsetLocal())
			method.visitJumpInsn(GOTO, jumper)
		}
		else
		{
			method.visitJumpInsn(GOTO, labelFor(pc))
		}
	}

	/**
	 * Emit code to jump to the target of the supplied edge conditionally, based
	 * on the supplied JVM branch opcode and the value on top of the stack.
	 * [program&#32;counter][L2PcOperand].  If condition is not satisfied,
	 * control continues at the next JVM instruction.
	 *
	 * @param branchOpcode
	 *   The JVM opcode for the branch instruction, as an [Int].
	 * @param edge
	 *   The [L2PcOperand] that indicates where to jump to.
	 */
	fun jumpIf(
		branchOpcode: Int,
		edge: L2PcOperand)
	{
		if (debugNicerJavaDecompilation)
		{
			val tempLabel = Label()
			method.visitJumpInsn(reverseOpcode(branchOpcode), tempLabel)
			intConstant(edge.offset())
			method.visitVarInsn(ISTORE, offsetLocal())
			method.visitJumpInsn(GOTO, jumper)
			method.visitLabel(tempLabel)
		}
		else
		{
			method.visitJumpInsn(branchOpcode, labelFor(edge.offset()))
		}
	}

	/**
	 * Emit code to conditionally branch to one of the specified
	 * [program&#32;counters][L2PcOperand].
	 *
	 * @param instruction
	 *   The [L2Instruction] that includes the operands.
	 * @param opcode
	 *  The JVM opcode, e.g., [Opcodes.IFEQ], that decides between the two
	 *  branch targets.
	 * @param success
	 *   The [L2PcOperand] that specifies the branch target in the event that
	 *   the opcode succeeds, i.e., actually branches.
	 * @param failure
	 *   The [L2PcOperand] that specifies the branch target in the event that
	 *   the opcode fails, i.e., does not actually branch and falls through to a
	 *   branch.
	 * @param successCounter
	 *   An [LongAdder] to increment each time the branch is taken.
	 * @param failureCounter
	 *   An [LongAdder] to increment each time the branch falls through.
	 */
	@Suppress("SpellCheckingInspection")
	fun branch(
		instruction: L2Instruction,
		opcode: Int,
		success: L2PcOperand,
		failure: L2PcOperand,
		successCounter: LongAdder,
		failureCounter: LongAdder)
	{
		val offset = instruction.offset
		if (offset + 1 == failure.offset())
		{
			// Note that *both* paths might lead to the next instruction.  This
			// is potentially useful for collecting stats about the frequency of
			// the branch directions.  Make sure to handle this case when
			// collecting all blocks that are targets of non-fallthrough
			// branches.
			generateBranch(opcode, successCounter, failureCounter, success)
			// Fall through to failurePc.
		}
		else
		{
			generateBranch(
				reverseOpcode(opcode),
				failureCounter,
				successCounter,
				failure)
			// If the success branch targets the next instruction, jump() will
			// fall through, otherwise it will jump to failure.
			jumpOrFallThrough(success)
		}
	}

	/**
	 * Generate a branch, with associated counter tracking if
	 * [instrumentBranches] is true.  In that case, the generated Java bytecodes
	 * have this form:
	 *
	 * * jump to notTakenStub if the given opcode's condition *fails*
	 * * increment takenCounter
	 * * jump to takenPc
	 * * notTakenStub: increment notTakenCounter
	 * * (fall through)
	 * * notTakenPc:
	 * * ...
	 * * takenPc:
	 * * ...
	 *
	 * @param branchOpcode
	 *   The opcode to effect the branch.  This will be reversed internally to
	 *   make it easier to increment the notTakenCounter before falling through.
	 * @param takenCounter
	 *   The [LongAdder] to increment when the branch is taken.
	 * @param notTakenCounter
	 *   The [LongAdder] to increment when the branch is not taken.
	 * @param takenEdge
	 *   The [L2PcOperand] to jump to if the branch is taken.
	 */
	private fun generateBranch(
		branchOpcode: Int,
		takenCounter: LongAdder,
		notTakenCounter: LongAdder,
		takenEdge: L2PcOperand)
	{
		if (instrumentBranches)
		{
			// Ensure the branch edge updates the passed LongAdder.
			val logNotTaken = Label()
			method.visitJumpInsn(reverseOpcode(branchOpcode), logNotTaken)
			loadLiteralObject(takenCounter)
			generateCall(longAdderIncrement)
			jump(takenEdge)
			method.visitLabel(logNotTaken)
			loadLiteralObject(notTakenCounter)
			generateCall(longAdderIncrement)
		}
		else
		{
			// Ignore the LongAdders.
			method.visitJumpInsn(branchOpcode, labelFor(takenEdge.offset()))
		}
	}

	/**
	 * Generate the constructor of the target [L2JVMChunk] subclass, which
	 * passes its sole argument, the chunk's [L2JVMChunk.Parameters], to the
	 * superclass's constructor.
	 */
	fun generateConstructor()
	{
		method = classNode.visitMethod(
			ACC_PUBLIC,
			"<init>",
			Type.getMethodDescriptor(
				Type.VOID_TYPE,
				Type.getType(L2JVMChunk.Parameters::class.java)),
			null,
			null)
		method.visitCode()
		loadReceiver()
		method.visitVarInsn(ALOAD, 1)
		L2JVMChunk.chunkConstructor.run {
			generateCall()
		}
		method.visitInsn(RETURN)
		finishMethod()
	}

	/**
	 * Dump the [L1&#32;instructions][L1Operation] that comprise the
	 * [function][A_RawFunction] to an appropriately named file.
	 *
	 * @param fileName
	 *   A [Path] to the file that should be written to.  The directory has been
	 *   created already.
	 * @return
	 *   The absolute path of the resultant file, for inclusion in a
	 *   [JVMChunkL1Source] annotation of the generated [L2JVMChunk] subclass,
	 *   or `null` if the file could not be written.
	 */
	private fun dumpL1SourceToFile(fileName: Path): String? =
		try
		{
			val source = buildString {
				append(chunkName)
				append(":\n\n")
				val disassembler = L1Disassembler(code!!)
				disassembler.print(this@buildString, IdentityHashMap(), 0)
			}
			val buffer = StandardCharsets.UTF_8.encode(source)
			val bytes = ByteArray(buffer.limit())
			buffer.get(bytes)
			Files.write(fileName, bytes)
			fileName.toAbsolutePath().toString()
		}
		catch (e: IOException)
		{
			log(
				Interpreter.loggerDebugJVM,
				Level.WARNING,
				"unable to write L1 for generated class {0}",
				classInternalName)
			null
		}


	/**
	 * Dump the [visualized][L2ControlFlowGraphVisualizer] [L2ControlFlowGraph]
	 * for the [Chunk] to an appropriately named file.
	 *
	 * @param full
	 *   Whether to produce a graph with full detail.  The alternative (`false`)
	 *   indicates it should leave off details of instructions and manifests.
	 * @param fileName
	 *   A [Path] to the file that should be written to.  The directory has been
	 *   created already.
	 * @return
	 *   The absolute path of the resultant file, for inclusion in a
	 *   [JVMChunkL2Source] annotation of the generated [L2JVMChunk] subclass.
	 */
	private fun dumpL2GraphToFile(
		full: Boolean,
		fileName: Path
	): String? =
		try
		{
			val builder = StringBuilder()
			val visualizer = L2ControlFlowGraphVisualizer(
				fileName = outputBaseName,
				name = chunkName,
				charactersPerLine = 80,
				controlFlowGraph = controlFlowGraph,
				visualizeLiveness = full,
				visualizeManifest = full,
				visualizeRegisterDescriptions = full,
				accumulator = builder,
				deltaManifestOnly = false)
			visualizer.visualize()
			val buffer = StandardCharsets.UTF_8.encode(builder.toString())
			val bytes = ByteArray(buffer.limit())
			buffer.get(bytes)
			Files.write(fileName, bytes)
			fileName.toAbsolutePath().toString()
		}
		catch (e: IOException)
		{
			log(
				Interpreter.loggerDebugJVM,
				Level.WARNING,
				"unable to write L2 for generated class {0}",
				classInternalName)
			null
		}
		catch (e: UncheckedIOException)
		{
			log(
				Interpreter.loggerDebugJVM,
				Level.WARNING,
				"unable to write L2 for generated class {0}",
				classInternalName)
			null
		}

	/**
	 * Generate the [L2JVMChunk.runChunk] method of the target [L2JVMChunk].
	 */
	fun generateRunChunk()
	{
		method = classNode.visitMethod(
			ACC_PUBLIC,
			Chunk::runChunk.name,
			Type.getMethodDescriptor(
				Type.getType(AvailObject::class.java),
				Type.getType(Interpreter::class.java),
				Type.INT_TYPE),
			null,
			null)
		method.visitParameter("interpreter", ACC_FINAL)
		method.visitParameterAnnotation(
			0,
			Type.getDescriptor(Nonnull::class.java),
			true)
		method.visitParameter(
			"offset",
			if (debugNicerJavaDecompilation) 0 else ACC_FINAL)
		var l2LineTableByL2: MutableList<Int>? = null
		if (debugJVM)
		{
			val dir = outputDirectory
			runCatching { Files.createDirectories(dir) }
			val baseFileName = outputBaseName

			// Note that we have to break the sources up if they are too large
			// for the constant pool.
			if (code !== null)
			{
				val l1Path = runCatching {
					dumpL1SourceToFile(dir.resolve("$baseFileName.l1"))
				}.getOrNull()
				if (l1Path !== null)
				{
					val annotation = method.visitAnnotation(
						Type.getDescriptor(JVMChunkL1Source::class.java),
						true)
					annotation.visit("sourcePath", l1Path)
					annotation.visitEnd()
				}
			}
			val l2GraphPath = runCatching {
				dumpL2GraphToFile(true, dir.resolve("$baseFileName.dot"))
			}.getOrNull()
			if (l2GraphPath !== null)
			{
				val annotation = method.visitAnnotation(
					Type.getDescriptor(JVMChunkL2Source::class.java),
					true)
				annotation.visit("sourcePath", l2GraphPath)
				annotation.visitEnd()
			}
			runCatching {
				dumpL2GraphToFile(
					false, dir.resolve("$baseFileName.simple.dot"))
			}
			val l2SourcePath = dir.resolve(
				"$baseFileName.${l2ListingFormat.extension}")
			l2LineTableByL2 = mutableListOf()
			var line = 1
			val builder = StringBuilder()
			instructions.forEach { instruction ->
				val block = instruction.basicBlock()
				if (instruction.offset == block.instructions()[0].offset)
				{
					builder.append("// #")
					builder.append(instruction.offset)
					builder.append(": ")
					block.zone?.let { z ->
						builder.append("[ZONE: ${z.zoneName}] ")
					}
					builder.append(block.name())
					builder.append('\n')
					line += block.name().count { it == '\n' } + 1
				}
				l2LineTableByL2.add(line)
				val instructionText = instruction.toString()
				builder.append(instructionText).append('\n')
				line += instructionText.count { it == '\n' } + 1
			}
			val listing = l2ListingFormat.wrap(
				className.substringBeforeLast('.'),
				outputBaseName,
				builder.toString())
			runCatching { l2SourcePath.writeText(listing) }
			classNode.sourceFile = l2SourcePath.fileName.toString()
		}
		val endLabel = Label()
		method.visitAnnotation(
			Type.getDescriptor(Nullable::class.java),
			true)
		if (debugNicerJavaDecompilation)
		{
			// When jumps are implemented via setting the offset and jumping
			// back to the main switch, the verifier can no longer prove that
			// variables are set before use.  Explicitly initialize them here
			// instead, before the methodHead.
			method.visitLocalVariable(
				"interpreter",
				Type.getDescriptor(Interpreter::class.java),
				null,
				methodHead,
				endLabel,
				interpreterLocal())
			method.visitLocalVariable(
				"offset",
				Type.INT_TYPE.descriptor,
				null,
				methodHead,
				endLabel,
				offsetLocal())
			initializeRegisterLocals(endLabel)
		}
		else if (debugJVM)
		{
			// Name the parameters and the register locals for the whole method,
			// so that a Java debugger shows each local as the L2 register it
			// holds.  The locals are not initialized here, so a register not
			// yet written has no meaningful value.
			method.visitLocalVariable(
				"interpreter",
				Type.getDescriptor(Interpreter::class.java),
				null,
				methodHead,
				endLabel,
				interpreterLocal())
			method.visitLocalVariable(
				"offset",
				Type.INT_TYPE.descriptor,
				null,
				methodHead,
				endLabel,
				offsetLocal())
			locals.forEach { (kind, value) ->
				value.forEach { (finalIndex, localIndex) ->
					method.visitLocalVariable(
						"${kind.prefix}$localIndex@$finalIndex",
						kind.jvmTypeString,
						null,
						methodHead,
						endLabel,
						localIndex)
				}
			}
		}
		method.visitLabel(methodHead)
		// Emit the lookupswitch instruction to select among the entry points.
		// Thu lookupswitch requires its values to be in ascending order.
		val entriesList = entryPoints.entries.sortedBy(Map.Entry<Int, *>::key)
		val offsets = IntArray(entryPoints.size) { entriesList[it].key }
		val entries = Array(entryPoints.size) { entriesList[it].value }
		method.visitCode()
		// :: switch (offset) {…}
		method.visitVarInsn(ILOAD, offsetLocal())
		val badOffsetLabel = Label()
		method.visitLookupSwitchInsn(badOffsetLabel, offsets, entries)
		// Translate the instructions, except for the freeze subgraphs.
		for (instruction in instructions)
		{
			if (instruction.basicBlock() in freezeBlocks) continue
			val label = labels[instruction.offset] ?: Label()
			method.visitLabel(label)
			method.visitLineNumber(
				when (l2LineTableByL2)
				{
					null -> instruction.offset
					else -> l2LineTableByL2[instruction.offset]
				},
				label)
			if (callTraceL2AfterEveryInstruction)
			{
				loadReceiver() // this, the chunk.
				loadInterpreter()
				intConstant(instruction.offset)
				// First line of the instruction toString.
				method.visitLdcInsn(
					instruction.toString()
						.split("\\n".toRegex(), 2)[0]
						.removeSuffix(":"))
				// Output any read register values, summarized.
				arbitraryValueArrayFromRegisters(instruction.sourceRegisters)
				// :; [chunk, interpreter, offset, duscription, valuesArray]
				generateCall(Interpreter.traceL2Method)
			}
			instruction.run {
				translateToJVM()
			}
		}
		// A chunk always ends with an explicit transfer of control, so we
		// shouldn't generate a return here.
		method.visitLabel(badOffsetLabel)

		// :: L2JVMChunk.badOffset(interpreter.offset);
		method.visitVarInsn(ILOAD, offsetLocal())
		generateCall(L2JVMChunk.badOffsetMethod)
		method.visitInsn(ATHROW)

		if (debugNicerJavaDecompilation)
		{
			method.visitLabel(jumper)
			method.visitJumpInsn(GOTO, methodHead)
		}

		// Visit each of the local variables to bind them to artificial register
		// names. At present, we just claim that every variable is live from the
		// methodHead until the endLabel, but we can always tighten this up
		// later if we care.
		method.visitLabel(endLabel)
		finishMethod()
	}

	/**
	 * Initialize every register local to a zero value, and declare it for
	 * debuggers.  This is only needed when [debugNicerJavaDecompilation] is
	 * set, since jumps then go through the [jumper], and the verifier can no
	 * longer prove that locals are set before use.
	 *
	 * @param endLabel
	 *   The [Label] at the end of the method, where the locals' scopes end.
	 */
	private fun initializeRegisterLocals(endLabel: Label)
	{
		locals
			.flatMap { (kind, value) ->
				value.map { (finalIndex, localIndex) ->
					Triple(kind, finalIndex, localIndex)
				}
			}
			.sortedBy(Triple<*, *, Int>::third)
			.forEach { (kind, finalIndex, localIndex) ->
				when (kind)
				{
					BOXED_KIND -> method.visitInsn(ACONST_NULL)
					INTEGER_KIND -> method.visitInsn(LCONST_0)
					FLOAT_KIND -> doubleConstant(0.0)
				}
				method.visitVarInsn(kind.jvmStoreInstruction, localIndex)
				method.visitLocalVariable(
					kind.prefix + finalIndex,
					kind.jvmTypeString,
					null,
					labelHere(),
					endLabel,
					localIndex)
			}
	}

	/**
	 * Generate the [Chunk.freeze] method of the target [L2JVMChunk],
	 * if the chunk has any freeze subgraphs.  Like [generateRunChunk], it
	 * uses a lookupswitch to start at the right offset, in this case the
	 * [A_RegisterDump.freezeOffset] of the continuation's register dump, and
	 * an offset of -1 returns immediately.  Its parameters occupy the same
	 * locals as runChunk's, so the register locals are shared, with the
	 * continuation in place of the [Interpreter], which it does not have.
	 * See doc/Optimization/Level_Two/Variable_elision.md §Freezing.The freeze
	 * method.
	 */
	fun generateFreeze()
	{
		if (freezeEntryPoints.isEmpty()) return
		isGeneratingFreeze = true
		methodHead = Label()
		jumper = Label()
		method = classNode.visitMethod(
			ACC_PUBLIC,
			Chunk::freeze.name,
			Type.getMethodDescriptor(
				Type.VOID_TYPE,
				Type.getType(AvailObject::class.java)),
			null,
			null)
		// The continuation's local is reassigned as frames are slid beneath
		// it (see loadFrozenContinuation), so the parameter is not final.
		method.visitParameter("continuation", 0)
		method.visitCode()
		val endLabel = Label()
		if (debugNicerJavaDecompilation)
		{
			initializeRegisterLocals(endLabel)
		}
		// :: offset = continuation.registerDump().freezeOffset();
		loadFrozenContinuation()
		generateCall(AvailObject.registerDumpMethod)
		generateCall(RegisterDumpDescriptor.freezeOffsetMethod)
		method.visitVarInsn(ISTORE, offsetLocal())
		method.visitLabel(methodHead)
		// The lookupswitch requires its values to be in ascending order, and
		// -1 precedes every offset.
		val returnLabel = Label()
		val badOffsetLabel = Label()
		val entriesList =
			freezeEntryPoints.entries.sortedBy(Map.Entry<Int, *>::key)
		val offsets = intArrayOf(-1) +
			IntArray(entriesList.size) { entriesList[it].key }
		val entries = arrayOf(returnLabel) +
			Array(entriesList.size) { entriesList[it].value }
		// :: switch (offset) {…}
		method.visitVarInsn(ILOAD, offsetLocal())
		method.visitLookupSwitchInsn(badOffsetLabel, offsets, entries)
		for (instruction in instructions)
		{
			if (instruction.basicBlock() !in freezeBlocks) continue
			val label = labels[instruction.offset] ?: Label()
			method.visitLabel(label)
			method.visitLineNumber(instruction.offset, label)
			instruction.run {
				translateToJVM()
			}
		}
		// :: return;
		method.visitLabel(returnLabel)
		method.visitInsn(RETURN)

		method.visitLabel(badOffsetLabel)
		// :: throw L2JVMChunk.badOffset(offset);
		method.visitVarInsn(ILOAD, offsetLocal())
		generateCall(L2JVMChunk.badOffsetMethod)
		method.visitInsn(ATHROW)

		if (debugNicerJavaDecompilation)
		{
			method.visitLabel(jumper)
			method.visitJumpInsn(GOTO, methodHead)
		}
		method.visitLabel(endLabel)
		finishMethod()
		isGeneratingFreeze = false
	}

	private fun labelHere(): Label =
		Label().also { method.visitLabel(it) }

	/** The final phase of JVM code generation. */
	fun classVisitEnd()
	{
		classNode.visitEnd()
	}

	/**
	 * Dump the specified JVM class bytes to an appropriately named temporary
	 * file.
	 */
	private fun dumpClassBytesToFile()
	{
		try
		{
			val dir = outputDirectory
			Files.createDirectories(dir)
			val classFile = dir.resolve("$outputBaseName.class")
			Files.write(classFile, classBytes!!)
		}
		catch (e: IOException)
		{
			log(
				Interpreter.loggerDebugJVM,
				Level.WARNING,
				"unable to write class bytes for generated class {0}",
				classInternalName)
		}
	}

	/**
	 * The size in bytes of the bytecode of the generated [Chunk.runChunk]
	 * method, measured by [createClassBytes], or zero before then.
	 */
	var runChunkBytecodeSize = 0
		private set

	/**
	 * Populate [classBytes], dumping to a file for debugging if indicated,
	 * and measure the [runChunkBytecodeSize].
	 */
	fun createClassBytes()
	{
		val writer = ClassWriter(COMPUTE_FRAMES)
		classNode.accept(writer)
		val bytes = writer.toByteArray()
		classBytes = bytes
		runChunkBytecodeSize = bytecodeSizeOf(bytes, Chunk::runChunk.name)
		if (debugJVM)
		{
			dumpClassBytesToFile()
		}
	}

	/**
	 * Answer the size in bytes of the bytecode of the named method of the
	 * given class file.  The method is copied into a scratch [ClassWriter],
	 * and the size is the offset of a label placed after its last
	 * instruction.  A label read by a [ClassReader] has no usable offset of
	 * its own, but one written by a [ClassWriter] does.
	 *
	 * @param bytes
	 *   The bytes of a class file.
	 * @param methodName
	 *   The name of the method to measure.
	 * @return
	 *   The size of the method's bytecode, or zero if there is no such
	 *   method.
	 */
	private fun bytecodeSizeOf(bytes: ByteArray, methodName: String): Int
	{
		var size = 0
		ClassReader(bytes).accept(
			object : ClassVisitor(ASM9, ClassWriter(0))
			{
				override fun visitMethod(
					access: Int,
					name: String,
					descriptor: String,
					signature: String?,
					exceptions: Array<out String>?
				): MethodVisitor? = when (name)
				{
					methodName -> object : MethodVisitor(
						ASM9,
						super.visitMethod(
							access, name, descriptor, signature, exceptions))
					{
						override fun visitMaxs(maxStack: Int, maxLocals: Int)
						{
							val end = Label()
							super.visitLabel(end)
							size = end.offset
							super.visitMaxs(maxStack, maxLocals)
						}
					}
					else -> null
				}
			},
			ClassReader.SKIP_FRAMES)
		return size
	}

	/**
	 * Load the class generated by [translate] into the running JVM, and answer
	 * its sole instance, constructed from the given [L2JVMChunk.Parameters].
	 * Note that a special [JVMChunkClassLoader] must be used, so that the
	 * static initialization has access to the necessary constants referenced
	 * from the bytecodes.
	 *
	 * @param parameters
	 *   The [L2JVMChunk.Parameters] that describe the chunk.
	 * @return
	 *   The new [L2JVMChunk].
	 */
	fun instantiate(parameters: L2JVMChunk.Parameters): L2JVMChunk
	{
		val validLiteralSet =
			literals.entries.filter { it.value.classLoaderIndex > -1 }
		val literalsArray = Array<Any>(validLiteralSet.size) { nil }
		for ((key, value) in validLiteralSet)
		{
			literalsArray[value.classLoaderIndex] = key
		}
		val loader = JVMChunkClassLoader()
		return loader.newJVMChunkFrom(
			chunkName,
			className,
			classBytes!!,
			literalsArray,
			parameters)!!
	}

	/**
	 * The JVM code generation phases, in order.
	 *
	 * @property action
	 *   The action to perform for this phase.
	 *
	 * @constructor
	 * Initialize the enum value.
	 *
	 * @param action
	 *   What to do for this phase.
	 */
	@Suppress("unused")
	internal enum class GenerationPhase constructor(
		private val action: (JVMTranslator) -> Unit)
	{
		/** Prepare to generate the JVM translation. */
		PREPARE(JVMTranslator::prepare),

		/** Prepare the constructor, invoked once via reflection. */
		GENERATE_CONSTRUCTOR(JVMTranslator::generateConstructor),

		/** Generate the runChunk() method. */
		GENERATE_RUN_CHUNK(JVMTranslator::generateRunChunk),

		/** Generate the freeze() method, if there are freeze subgraphs. */
		GENERATE_FREEZE(JVMTranslator::generateFreeze),

		/**
		 * Create the static &lt;clinit&gt; method for capturing constants.
		 * This must happen after the method has created any [LiteralAccessor]
		 * entries in the [literals] map.
		 */
		GENERATE_STATIC_INITIALIZER(JVMTranslator::generateStaticInitializer),

		/** Indicate code emission has completed. */
		VISIT_END(JVMTranslator::classVisitEnd),

		/** Create a byte array that would be the content of a class file. */
		CREATE_CLASS_BYTES(JVMTranslator::createClassBytes);

		/** Statistic about this L2 -> JVM translation phase. */
		private val statistic = Statistic(FINAL_JVM_TRANSLATION_TIME, name)

		companion object
		{
			/** A private array of phases. */
			private val all = entries.toTypedArray()

			/**
			 * Execute all JVM generation phases.
			 *
			 * @param jvmTranslator
			 *   The [JVMTranslator] for which to execute.
			 */
			fun executeAll(jvmTranslator: JVMTranslator)
			{
				val interpreter = AvailThread.currentOrNull?.interpreter
				for (phase in all)
				{
					val before = AvailRuntimeSupport.captureNanos()
					phase.action(jvmTranslator)
					if (interpreter !== null)
					{
						phase.statistic.record(
							AvailRuntimeSupport.captureNanos() - before,
							interpreter.interpreterIndex)
					}
				}
			}
		}
	}

	/**
	 * Translate the embedded [Chunk] into a [L2JVMChunk].
	 */
	fun translate()
	{
		classNode.visit(
			V11,
			ACC_PUBLIC or ACC_FINAL,
			classInternalName,
			null,
			L2JVMChunk::class.java.name.replace('.', '/'),
			null)
		classNode.visitSource(sourceFileName, null)
		GenerationPhase.executeAll(this)
	}

	/**
	 * Given a list of input registers and list of corresponding output
	 * registers, move from each input to each output, but through temps to
	 * avoid clobbering them if the lists overlap.
	 */
	fun transferPairwise(
		inputs: List<L2Register<*>>,
		outputs: List<L2Register<*>>)
	{
		// Transfer from the sources to the corresponding destinations.  Most of
		// these pairs will have been assigned to the same register, and can be
		// elided.
		val transferPairs = (inputs zip outputs)
			.filter { (read, write) -> read.finalIndex != write.finalIndex }
		// It's possible that the read registers and write registers overlap
		// with each other, so use the JVM operand stack as temp storage.  Int
		// registers move as whole longs, never through the int view.
		if (transferPairs.isNotEmpty())
		{
			// First push each (non-elided) read.
			transferPairs.forEach { (read, _) ->
				when (read.kind)
				{
					INTEGER_KIND -> loadLongRegister(read)
					else -> loadRegister(read)
				}
			}
			// Now pop into each corresponding write register in reverse order.
			transferPairs.reversed().forEach { (_,  write) ->
				when (write.kind)
				{
					INTEGER_KIND -> storeLong(write)
					else -> store(write)
				}
			}
		}

	}

	companion object
	{
		/**
		 * When true, this produces slightly slower code that can be decompiled
		 * from bytecodes into Java code without introduce tons of duplicated
		 * code. The body of the method should be decompilable as something
		 * like:
		 *
		 * ```
		 * while(true) {
		 *   switch(offset) {
		 *     case 0:...
		 *     case 10:...
		 *     etc.
		 *   }
		 * }
		 * ```
		 *
		 * In this scenario, a jump to case X is coded as a write to the
		 * `offset` variable, followed by a jump to the loop head, which will
		 * look like an assignment and a continue statement.
		 *
		 * It's unclear how much slower this is than a direct jump (which is
		 * what is generated when this flag is false), but it's probably not a
		 * big difference.
		 */
		const val debugNicerJavaDecompilation = false

		/**
		 * The form in which the L2 listing for each generated class is dumped,
		 * when [debugJVM] is enabled.
		 */
		val l2ListingFormat = L2ListingFormat.KOTLIN

		/**
		 * The forms in which the L2 listing of a generated class can be
		 * dumped.  Each form keeps every line of the listing where it is, so
		 * the class's line numbers, which refer to listing lines, stay valid.
		 * A source form declares the generated class, in its own package,
		 * around the listing, which sits inside a block comment; a debugger
		 * that finds a frame's source by its class name, given a source root
		 * at [baseDirectoryForGraphs], then shows the L2 instruction at each
		 * frame.  The declaration shares the listing's first line, which is
		 * always a block header.
		 *
		 * @property extension
		 *   The file extension of the dumped listing.
		 * @constructor
		 *   Create a listing format.
		 * @param extension
		 *   The file extension of the dumped listing.
		 */
		enum class L2ListingFormat(val extension: String)
		{
			/**
			 * The listing as plain text, `<class>.l2`.  A debugger cannot find
			 * it by class name.
			 */
			TEXT("l2")
			{
				override fun wrap(
					packageName: String,
					simpleName: String,
					listing: String
				): String = listing
			},

			/**
			 * The listing as a Java source, `<class>.java`.  This requires
			 * every segment of the class name to be a Java identifier.
			 */
			JAVA("java")
			{
				override fun wrap(
					packageName: String,
					simpleName: String,
					listing: String
				): String =
					"package $packageName; final class $simpleName { /* " +
						javaCommentSafe(listing) + "*/ }\n"
			},

			/**
			 * The listing as a Kotlin source, `<class>.kt`, with every name
			 * segment in backticks, so that segments that are not
			 * identifiers, such as `0000_group_by_#1 (2)`, can still be
			 * declared.  Kotlin block comments nest, so the listing's `/&#42;`
			 * and `*&#47;` are both broken apart.
			 */
			KOTLIN("kt")
			{
				override fun wrap(
					packageName: String,
					simpleName: String,
					listing: String
				): String
				{
					val quotedPackage = packageName
						.split('.')
						.joinToString(".") { "`$it`" }
					val safeListing = listing
						.replace("/*", "/ *")
						.replace("*/", "* /")
					return "package $quotedPackage; class `$simpleName` { /* " +
						safeListing + "*/ }\n"
				}
			};

			/**
			 * Answer the content of the dumped listing for a generated class.
			 *
			 * @param packageName
			 *   The dotted package name of the generated class.
			 * @param simpleName
			 *   The simple name of the generated class.
			 * @param listing
			 *   The L2 listing.
			 * @return
			 *   The file content, whose lines correspond one to one with the
			 *   listing's.
			 */
			abstract fun wrap(
				packageName: String,
				simpleName: String,
				listing: String
			): String
		}

		/**
		 * Whether generated classes are named for the Avail function they
		 * translate as closely as the JVM permits, with spaces, `#`, `%`, and
		 * parentheses, as in the class
		 * `0000_group_by_#1 (2).group_by_#1` of the package
		 * `avail.optimizer.jvm.generated.Maps`.  Such names cannot be declared
		 * in Java, so they need [l2ListingFormat] to be
		 * [L2ListingFormat.KOTLIN] (or [L2ListingFormat.TEXT]).  When `false`,
		 * every name segment is a [Java&#32;identifier][javaIdentifier].
		 */
		const val useOriginalClassNames = true

		/**
		 * A regex [Pattern] to rewrite function names like '"foo_"[1][3]' to
		 * '"foo_"_1_3', naming each nested block by its index.
		 */
		private val subblockRewriter =
			Pattern.compile("\\[(\\d+)]")

		/**
		 * A regex [Pattern] to strip out leading and trailing quotes from a
		 * potential class name.
		 */
		private val classNameUnquoter =
			Pattern.compile("^\"(.*)\"([^\"]*)$")

		/**
		 * The reserved words of Java, which cannot serve as identifiers even
		 * though every character in them is legal.
		 */
		private val javaReservedWords = setOf(
			"abstract", "assert", "boolean", "break", "byte", "case", "catch",
			"char", "class", "const", "continue", "default", "do", "double",
			"else", "enum", "extends", "false", "final", "finally", "float",
			"for", "goto", "if", "implements", "import", "instanceof", "int",
			"interface", "long", "native", "new", "null", "package", "private",
			"protected", "public", "return", "short", "static", "strictfp",
			"super", "switch", "synchronized", "this", "throw", "throws",
			"transient", "true", "try", "void", "volatile", "while", "_")

		/**
		 * The longest function name, in characters, that a generated class
		 * name carries in full.  A longer one keeps only its first and last
		 * characters, half of [maximumFunctionNameLength] of each.
		 */
		private const val maximumFunctionNameLength = 50

		/**
		 * Answer a Java identifier derived from the given text, so that it can
		 * serve as a package segment or class name that Java tools, such as
		 * debuggers, accept.  Each run of characters that cannot appear in a
		 * Java identifier becomes a single `_`, a leading digit gains a `_`
		 * before it, and a reserved word gains a `_` after it.
		 *
		 * @param text
		 *   The text to convert, such as a module or method name.
		 * @return
		 *   A non-empty Java identifier.
		 */
		private fun javaIdentifier(text: String): String
		{
			val builder = StringBuilder()
			var inForbiddenRun = false
			text.forEach { ch ->
				if (Character.isJavaIdentifierPart(ch)
					&& !Character.isIdentifierIgnorable(ch)
					&& ch != '$')
				{
					builder.append(ch)
					inForbiddenRun = false
				}
				else if (!inForbiddenRun)
				{
					builder.append('_')
					inForbiddenRun = true
				}
			}
			if (builder.isEmpty()
				|| !Character.isJavaIdentifierStart(builder[0]))
			{
				builder.insert(0, '_')
			}
			val identifier = builder.toString()
			return if (identifier in javaReservedWords) "${identifier}_"
				else identifier
		}

		/**
		 * A regex [Pattern] matching a run of backslashes that is followed by
		 * a `u`, which Java reads as a Unicode escape, even in a comment, when
		 * the run has odd length.
		 */
		private val unicodeEscapeStart = Pattern.compile("""(\\+)(?=u)""")

		/**
		 * Answer the given text altered just enough to appear inside a Java
		 * block comment without ending it or forming a Unicode escape: each
		 * `*&#47;` becomes `* /`, and each odd-length run of backslashes
		 * before a `u` gains one more backslash.  No line breaks are added or
		 * removed, so line numbers within the text are preserved.
		 *
		 * @param text
		 *   The text to place in a block comment.
		 * @return
		 *   The safe text.
		 */
		private fun javaCommentSafe(text: String): String
		{
			val unterminated = text.replace("*/", "* /")
			val matcher = unicodeEscapeStart.matcher(unterminated)
			return matcher.replaceAll { match ->
				val run = match.group(1)
				Matcher.quoteReplacement(
					if (run.length % 2 == 1) "$run\\" else run)
			}
		}

		/**
		 * Whether to emit JVM instructions to invoke [Interpreter.traceL2]
		 * before each [L2Instruction].
		 *
		 * NOTE: This is a feature switch. If you want to enter the area of
		 * code that is protected by this switch, set the to true.
		 */
		const val callTraceL2AfterEveryInstruction = false

		/** Helper for stripping "_TAG" from end of tag names. */
		val tagEndPattern: Pattern = Pattern.compile("_TAG$")

		/**
		 * Answer the JVM local for the receiver of a generated implementation
		 * of [L2JVMChunk.runChunk].
		 *
		 * @return
		 *   The receiver local.
		 */
		private fun receiverLocal(): Int = 0

		/**
		 * Answer the JVM local for the [Interpreter] formal parameter of a
		 * generated implementation of [L2JVMChunk.runChunk].
		 *
		 * @return
		 *   The `Interpreter` formal parameter local.
		 */
		fun interpreterLocal(): Int = 1

		/**
		 * Answer the JVM local for the continuation formal parameter of a
		 * generated implementation of [Chunk.freeze].
		 *
		 * @return
		 *   The continuation formal parameter local.
		 */
		fun frozenContinuationLocal(): Int = 1

		/**
		 * `true` to enable JVM debugging, `false` otherwise. When enabled, the
		 * generated JVM code dumps verbose information just prior to each L2
		 * instruction.
		 */
		var debugJVM = true  // false

		/**
		 * Counters for the class prefix names, to avoid name collisions.
		 */
		val nameCounters: MutableMap<String, AtomicInteger> =
			ConcurrentHashMap()

		/**
		 * The [Path] under which L2 optimizer trace information is recorded,
		 * when [debugJVM] is enabled.
		 */
		val baseDirectoryForGraphs: Path = Paths.get("debug", "jvm")

		/**
		 * Compute the JVM class name, output directory, and base file name,
		 * incrementing the per-function usage counter.  Creates the output
		 * directory when [debugJVM] is `true`.
		 *
		 * This single method is the canonical source of the naming and
		 * directory layout used for all L2 debug output.  Both [JVMTranslator]
		 * (for the final output files) and [L2Optimizer] (for per-pass
		 * snapshots, when [L2Optimizer.perPassL2] is `true`) call this method,
		 * each obtaining their own sibling output directory.
		 *
		 * Each translation of a function gets a package of its own, in which
		 * the class is named for the function.  When [useOriginalClassNames]
		 * is `true`, that package is
		 * `avail.optimizer.jvm.generated.<module>.<line>_<function> (<n>)`,
		 * keeping the function's own spelling wherever the JVM permits it.
		 * Otherwise it is
		 * `avail.optimizer.jvm.generated.<module>.L<line>_<function>_v<n>`,
		 * with every segment a [Java&#32;identifier][javaIdentifier].  Either
		 * way, an overlong function name keeps only its two ends.
		 *
		 * The output directory mirrors the package under
		 * [baseDirectoryForGraphs], and every file written there for the class
		 * is named `<function>.<extension>`.  In particular, the L2 listing
		 * that the class's line numbers refer to is written in the
		 * [l2ListingFormat], and is also the class's `SourceFile`, so a
		 * debugger given a source root at [baseDirectoryForGraphs] shows the
		 * L2 instruction at each frame of the class.
		 *
		 * @param pathData
		 *   The [CodeLoggingPathData] containing the naming fields.
		 * @return
		 *   A [Triple] of `(classInternalName, dir, baseFileName)`.
		 */
		fun prepareOutputDirectory(
			pathData: CodeLoggingPathData
		): Triple<String, Path, String>
		{
			val (moduleName, methodName, lineNumber) = pathData
			if (useOriginalClassNames)
			{
				// Characters that the JVM or the file system rejects in a name
				// become '%', and whitespace becomes '_'; everything else,
				// such as '#' and parentheses, is kept.
				var clean = subblockRewriter.matcher(methodName)
					.replaceAll("#$1")
				clean = classNameUnquoter.matcher(clean).replaceAll("$1$2")
				clean = clean
					.replace(Regex("""[\[\]\\/.:*?;"'<>|\p{Cntrl}]+"""), "%")
					.replace(Regex("\\s"), "_")
				if (clean.length > maximumFunctionNameLength)
				{
					val half = maximumFunctionNameLength / 2
					clean = clean.take(half) + "%%%" + clean.takeLast(half)
				}
				val counter = nameCounters.computeIfAbsent(
					"$moduleName.$clean") { AtomicInteger(1) }
				val counterValue = counter.getAndIncrement()
				val classInternalName = "avail/optimizer/jvm/generated/" +
					"$moduleName/%04d_%s (%d)/%s".format(
						lineNumber, clean, counterValue, clean)
				val dir = outputDirectoryFor(classInternalName)
				if (debugJVM) runCatching { Files.createDirectories(dir) }
				return Triple(classInternalName, dir, clean)
			}
			var functionName =
				subblockRewriter.matcher(methodName).replaceAll("_$1")
			functionName =
				classNameUnquoter.matcher(functionName).replaceAll("$1$2")
			functionName = javaIdentifier(functionName)
			if (functionName.length > maximumFunctionNameLength)
			{
				val half = maximumFunctionNameLength / 2
				functionName = functionName.take(half) + "___" +
					functionName.takeLast(half)
			}
			val moduleIdentifier = javaIdentifier(moduleName)
			val counter = nameCounters.computeIfAbsent(
				"$moduleIdentifier.$functionName") { AtomicInteger(1) }
			val counterValue = counter.getAndIncrement()
			val translationPackage =
				"L%04d_%s_v%d".format(lineNumber, functionName, counterValue)
			val classInternalName = "avail/optimizer/jvm/generated/" +
				"$moduleIdentifier/$translationPackage/$functionName"
			val dir = outputDirectoryFor(classInternalName)
			if (debugJVM) runCatching { Files.createDirectories(dir) }
			return Triple(classInternalName, dir, functionName)
		}

		/**
		 * Answer the directory into which the debug files for the generated
		 * class with the given internal name are written: the class's package
		 * path, under [baseDirectoryForGraphs].
		 *
		 * @param classInternalName
		 *   The internal (slash-separated) name of a generated class.
		 * @return
		 *   The output directory.
		 */
		private fun outputDirectoryFor(classInternalName: String): Path =
			baseDirectoryForGraphs.resolve(
				classInternalName.substringBeforeLast('/'))

		/**
		 * Convenience overload of [prepareOutputDirectory] that builds a
		 * [CodeLoggingPathData] from [code] first.
		 *
		 * @param code
		 *   The [A_RawFunction] being compiled, or `null` for the default
		 *   chunk.
		 * @return
		 *   A [Triple] of `(classInternalName, dir, baseFileName)`.
		 */
		fun prepareOutputDirectory(
			code: A_RawFunction?
		): Triple<String, Path, String> =
			prepareOutputDirectory(CodeLoggingPathData.from(code))

		/**
		 * A reusable empty array of Java `Object`.
		 */
		@ReferencedInGeneratedCode
		@JvmField
		val emptyArrayOfObject = emptyArray<Any>()

		/** A static [CheckedField] for accessing [emptyArrayOfObject]. */
		val emptyArrayOfObjectField = staticField(::emptyArrayOfObject)
	}

	init
	{
		val computedInternalName = controlFlowGraph.reservedClassInternalName
			?: prepareOutputDirectory(code).first
		classInternalName = computedInternalName
		className = computedInternalName.replace('/', '.')
	}
}
