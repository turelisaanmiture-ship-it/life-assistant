import { Module } from "@nestjs/common";
import { DevUserGuard } from "../common/dev-user.guard.js";
import { InMemoryTransactionsRepository } from "./in-memory-transactions.repository.js";
import { TransactionsController } from "./transactions.controller.js";
import { TRANSACTIONS_REPOSITORY } from "./transactions.repository.js";
import { TransactionsService } from "./transactions.service.js";

@Module({
  controllers: [TransactionsController],
  providers: [
    TransactionsService,
    DevUserGuard,
    InMemoryTransactionsRepository,
    { provide: TRANSACTIONS_REPOSITORY, useExisting: InMemoryTransactionsRepository }
  ]
})
export class TransactionsModule {}
