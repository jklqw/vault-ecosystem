import { Type } from 'class-transformer';
import {
  IsBoolean,
  IsIn,
  IsInt,
  IsNumber,
  IsOptional,
  IsString,
  Max,
  MaxLength,
  Min,
  MinLength,
} from 'class-validator';
import { LIMITS } from '@syncboard/shared';
import { BOARD_TEMPLATES, BOARD_TYPES, type BoardTemplate, type BoardType } from '../templates';

export const BOARD_FILTERS = ['recent', 'owned', 'shared', 'favorites', 'archived'] as const;

export type BoardFilter = (typeof BOARD_FILTERS)[number];

export class CreateBoardDto {
  @IsString()
  @MinLength(1)
  @MaxLength(LIMITS.BOARD_TITLE_MAX)
  title!: string;

  @IsOptional()
  @IsIn(BOARD_TYPES)
  type?: BoardType;

  @IsOptional()
  @IsIn(BOARD_TEMPLATES)
  template?: BoardTemplate;

  @IsOptional()
  @IsString()
  @MaxLength(LIMITS.FOLDER_NAME_MAX)
  folderName?: string;

  @IsOptional()
  @IsBoolean()
  isEncrypted?: boolean;

  @IsOptional()
  @IsInt()
  @Min(2)
  @Max(2)
  encryptionVersion?: number;

  @IsOptional()
  @IsString()
  @MaxLength(16_384)
  ownerWrappedBoardKey?: string;
}

export class CreateEncryptedUpdateDto {
  @IsString()
  @MinLength(2)
  @MaxLength(LIMITS.MAX_WS_FRAME_BYTES)
  envelopeJson!: string;
}

export class UpdateBoardDto {
  @IsOptional()
  @IsString()
  @MinLength(1)
  @MaxLength(LIMITS.BOARD_TITLE_MAX)
  title?: string;

  @IsOptional()
  @IsString()
  @MaxLength(LIMITS.FOLDER_NAME_MAX)
  folderName?: string;

  @IsOptional()
  @IsBoolean()
  isFavorite?: boolean;

  @IsOptional()
  @IsBoolean()
  isArchived?: boolean;
}

export class BoardQueryDto {
  @IsOptional()
  @IsIn(BOARD_FILTERS)
  filter?: BoardFilter;

  @IsOptional()
  @IsString()
  @MaxLength(200)
  search?: string;

  @IsOptional()
  @IsString()
  @MaxLength(120)
  folder?: string;

  @IsOptional()
  @Type(() => Number)
  @IsInt()
  @Min(1)
  @Max(100)
  limit?: number;

  @IsOptional()
  @IsString()
  @MaxLength(512)
  cursor?: string;
}

export class CreateCommentDto {
  @IsString()
  @MinLength(1)
  @MaxLength(LIMITS.COMMENT_BODY_MAX)
  body!: string;

  @IsOptional()
  @IsNumber()
  x?: number;

  @IsOptional()
  @IsNumber()
  y?: number;

  @IsOptional()
  @IsString()
  @MaxLength(64)
  elementId?: string;

  @IsOptional()
  @IsString()
  @MaxLength(64)
  parentId?: string;
}

export class ResolveCommentDto {
  @IsBoolean()
  resolved!: boolean;
}

export class CreateSnapshotDto {
  @IsString()
  @MinLength(1)
  @MaxLength(LIMITS.SNAPSHOT_LABEL_MAX)
  label!: string;
}
