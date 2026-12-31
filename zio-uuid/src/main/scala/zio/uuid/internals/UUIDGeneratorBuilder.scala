package zio.uuid.internals

import zio.{Clock, Ref, Semaphore, UIO, ZIO}

import java.util.concurrent.TimeUnit

private[zio] final case class GeneratorState(lastUsedEpochMillis: Long, sequence: Long)

private[zio] object GeneratorState {
  val initial: GeneratorState = GeneratorState(lastUsedEpochMillis = 0L, sequence = 0L)
}

private[zio] object UUIDGeneratorBuilder {
  type UUIDBuilder[UUIDvX] = (Long, Long, Long) => UUIDvX

  def generate[UUIDvX](
    state: Ref[GeneratorState],
    mutex: Semaphore,
    random: zio.Random,
    clock: Clock,
    builder: UUIDBuilder[UUIDvX],
    maxSequence: Long,
  ): UIO[UUIDvX] =
    for {
      modifiedState <- mutex.withPermit {
                         for {
                           timestamp     <- clock.currentTime(TimeUnit.MILLISECONDS)
                           modifiedState <- state.modify { currentState =>
                                              val lastTimestamp = currentState.lastUsedEpochMillis
                                              val newState      =
                                                if (timestamp > lastTimestamp)
                                                  GeneratorState(lastUsedEpochMillis = timestamp, sequence = 0L)
                                                else if (currentState.sequence < maxSequence)
                                                  // Same millisecond, or the clock ran backward
                                                  GeneratorState(lastUsedEpochMillis = lastTimestamp, sequence = currentState.sequence + 1)
                                                else
                                                  // The sequence is full. Restarting it in the same millisecond would break the order of the UUIDs
                                                  GeneratorState(lastUsedEpochMillis = lastTimestamp + 1, sequence = 0L)
                                              (newState, newState)
                                            }
                         } yield modifiedState
                       }
      random        <- random.nextLong
    } yield builder(
      modifiedState.lastUsedEpochMillis,
      modifiedState.sequence,
      random,
    )

  // noinspection YieldingZIOEffectInspection
  def buildGenerator[UUIDvX](builder: UUIDBuilder[UUIDvX], maxSequence: Long): UIO[UIO[UUIDvX]] =
    for {
      state  <- Ref.make(GeneratorState.initial)
      mutex  <- Semaphore.make(1)
      random <- ZIO.random
      clock  <- ZIO.clock
    } yield generate(state, mutex, random, clock, builder, maxSequence)
}
