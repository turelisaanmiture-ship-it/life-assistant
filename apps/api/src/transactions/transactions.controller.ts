import { Body, Controller, Delete, Get, Param, Patch, Post, Query, UseGuards } from "@nestjs/common";
import type { Transaction, TransactionSummary } from "@life-assistant/contracts";
import { DevUserGuard } from "../common/dev-user.guard.js";
import { CurrentUser, type RequestUser } from "../common/current-user.decorator.js";
import { TransactionsService } from "./transactions.service.js";

@Controller("transactions")
@UseGuards(DevUserGuard)
export class TransactionsController {
  constructor(private readonly transactions: TransactionsService) {}

  @Get()
  list(@CurrentUser() user: RequestUser, @Query() query: unknown): Promise<Transaction[]> {
    return this.transactions.list(user.id, query);
  }

  @Get("summary")
  summary(@CurrentUser() user: RequestUser, @Query() query: unknown): Promise<TransactionSummary> {
    return this.transactions.summary(user.id, query);
  }

  @Post()
  create(@CurrentUser() user: RequestUser, @Body() body: unknown): Promise<Transaction> {
    return this.transactions.create(user.id, body);
  }

  @Patch(":id")
  update(@CurrentUser() user: RequestUser, @Param("id") id: string, @Body() body: unknown): Promise<Transaction> {
    return this.transactions.update(user.id, id, body);
  }

  @Delete(":id")
  softDelete(@CurrentUser() user: RequestUser, @Param("id") id: string): Promise<Transaction> {
    return this.transactions.softDelete(user.id, id);
  }

  @Post(":id/restore")
  restore(@CurrentUser() user: RequestUser, @Param("id") id: string): Promise<Transaction> {
    return this.transactions.restore(user.id, id);
  }
}
