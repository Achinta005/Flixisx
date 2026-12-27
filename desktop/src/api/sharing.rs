use super::*;
use crate::models::{AccessList, Directory, ShareTarget, SharedLibrary};
use std::collections::BTreeMap;

impl FlixisxApi {
    pub async fn directory(&self, search: &str, cursor: &str) -> Result<Directory> {
        let req = self
            .client
            .get(self.endpoint("users"))
            .query(&[("search", search), ("cursor", cursor)]);
        Self::decode(self.authenticated(req).await?).await
    }

    pub async fn access(&self, target: &ShareTarget) -> Result<AccessList> {
        self.request_json(Method::GET, &target.path(), None).await
    }

    pub async fn share(
        &self,
        target: &ShareTarget,
        roles: BTreeMap<String, String>,
    ) -> Result<AccessList> {
        let recipients = roles
            .into_iter()
            .map(|(user_id, role)| json!({"userId":user_id, "role":role}))
            .collect::<Vec<_>>();
        self.request_json(
            Method::PUT,
            &format!("{}/recipients", target.path()),
            Some(json!({"recipients":recipients})),
        )
        .await
    }

    pub async fn revoke(&self, target: &ShareTarget, id: &str) -> Result<AccessList> {
        self.request_json(
            Method::DELETE,
            &format!("{}/recipients/{id}", target.path()),
            None,
        )
        .await
    }

    pub async fn shared_library(&self) -> Result<Option<SharedLibrary>> {
        let mut all = SharedLibrary::default();
        let mut cursor = String::new();
        loop {
            let req = self
                .client
                .get(self.endpoint("shared-with-me"))
                .query(&[("cursor", &cursor)]);
            let resp = self.authenticated(req).await?;
            if resp.status() == StatusCode::NOT_FOUND {
                return Ok(None);
            }
            let page: SharedLibrary = Self::decode(resp).await?;
            all.folders.extend(page.folders);
            all.tracks
                .extend(page.tracks.into_iter().filter(|t| t.track.shared()));
            match page.next_cursor {
                Some(next) if !next.is_empty() && next != cursor => cursor = next,
                _ => return Ok(Some(all)),
            }
        }
    }

    pub async fn shared_edit(&self, method: Method, path: &str, body: Value) -> Result<()> {
        self.request_json::<Value>(method, &format!("shared/{path}"), Some(body))
            .await?;
        Ok(())
    }
}
