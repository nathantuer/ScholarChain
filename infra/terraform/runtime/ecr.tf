# The one ECR repository of the services image (H12-A12). Every service role runs the same image;
# the role comes from SCHOLARCHAIN_SERVICE_ROLE (SERVICES.md section 7).
#
# - IMMUTABLE tags: a Git SHA tag can never be re-pointed, so a task definition's tag always means
#   the same image (deploy.sh tags by Git SHA; rollback.sh selects an older SHA).
# - Scan on push (basic scanning [U] for the price: basic scan-on-push is expected to be free).
# - AES256 encryption (AWS-managed, H12-A7).
# - force_delete = false: deleting the repository while it holds images fails (human data deletion).

resource "aws_ecr_repository" "services" {
  name                 = module.naming.ecr_repository_name
  image_tag_mutability = "IMMUTABLE"
  force_delete         = false

  image_scanning_configuration {
    scan_on_push = true
  }

  encryption_configuration {
    encryption_type = "AES256"
  }
}

# Lifecycle: untagged images (failed or partial pushes) expire after 1 day; of the rest, the newest
# ecr_keep_images are kept. Rollback can only reach a kept image; rollback.sh never deletes one.
resource "aws_ecr_lifecycle_policy" "services" {
  repository = aws_ecr_repository.services.name

  policy = jsonencode({
    rules = [
      {
        rulePriority = 1
        description  = "Expire untagged images after 1 day"
        selection = {
          tagStatus   = "untagged"
          countType   = "sinceImagePushed"
          countUnit   = "days"
          countNumber = 1
        }
        action = { type = "expire" }
      },
      {
        rulePriority = 2
        description  = "Keep the newest ${var.ecr_keep_images} images"
        selection = {
          tagStatus   = "any"
          countType   = "imageCountMoreThan"
          countNumber = var.ecr_keep_images
        }
        action = { type = "expire" }
      },
    ]
  })
}
